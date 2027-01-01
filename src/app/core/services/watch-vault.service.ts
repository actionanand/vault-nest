import { InjectionToken, Service, computed, inject, signal } from '@angular/core';
import { Capacitor, registerPlugin } from '@capacitor/core';
import type { VaultItem } from '../models/vault.models';
import { AuthStore } from './auth.store';
import { VaultStore } from './vault.store';
import {
  WatchVaultSelectionStore,
  watchVaultPassword,
  watchVaultUsername,
} from './watch-vault-selection.store';

export interface WatchStatus {
  readonly available: boolean;
  readonly connected: boolean;
  readonly nodeCount: number;
  readonly pairedNodeCount: number;
  readonly unreachableNodeCount?: number;
  readonly offlineWatchIds?: readonly string[];
  readonly connectionHint?: string;
}

interface WatchSyncResult {
  readonly success: boolean;
  readonly count: number;
  readonly nodeCount: number;
}

interface WatchVaultNativePlugin {
  getStatus(): Promise<WatchStatus>;
  sync(options: {
    readonly entries: readonly WatchTransferEntry[];
    readonly pinRequired: boolean;
  }): Promise<WatchSyncResult>;
  clear(): Promise<{ readonly success: boolean; readonly nodeCount: number }>;
  reset(): Promise<{ readonly success: boolean }>;
  forgetOffline(options: {
    readonly watchIds: readonly string[];
  }): Promise<{ readonly forgottenCount: number }>;
}

interface WatchTransferEntry {
  readonly id: string;
  readonly title: string;
  readonly username: string;
  readonly password: string;
  readonly updatedAt: string;
}

export const WATCH_VAULT_NATIVE = new InjectionToken<WatchVaultNativePlugin>('WatchVault bridge', {
  providedIn: 'root',
  factory: () => registerPlugin<WatchVaultNativePlugin>('WatchVault'),
});

@Service()
export class WatchVaultService {
  private readonly auth = inject(AuthStore);
  private readonly vault = inject(VaultStore);
  private readonly native = inject(WATCH_VAULT_NATIVE);
  readonly selections = inject(WatchVaultSelectionStore);
  readonly status = signal<WatchStatus>({
    available: Capacitor.getPlatform() === 'android',
    connected: false,
    nodeCount: 0,
    pairedNodeCount: 0,
  });
  readonly busy = signal(false);
  readonly failed = signal(false);
  readonly message = signal('');
  readonly selectedItems = computed(() =>
    this.selections.entryIds().flatMap((id) => {
      const item = this.vault.activeItems().find((candidate) => candidate.id === id);
      return item && watchVaultPassword(item) ? [item] : [];
    }),
  );
  readonly availableItems = computed(() =>
    this.vault
      .activeItems()
      .filter((item) => watchVaultPassword(item) && !this.selections.contains(item.id)),
  );
  readonly syncRequired = computed(() => this.selections.needsSync(this.vault.activeItems()));
  readonly pendingRemoval = computed(() => {
    const selectedIds = new Set(this.selectedItems().map((item) => item.id));
    return this.selections.possibleEntryIds().some((id) => !selectedIds.has(id));
  });
  readonly canSync = computed(() => {
    const count = this.selectedItems().length;
    return (
      this.auth.isUnlocked() &&
      this.status().available &&
      !this.busy() &&
      ((this.selections.integrationEnabled() && (count > 0 || this.syncRequired())) ||
        (count === 0 && this.pendingRemoval()))
    );
  });

  async initialise(): Promise<void> {
    await this.selections.load();
    await this.refreshStatus();
  }

  async add(item: VaultItem, includeUsername = false): Promise<boolean> {
    return this.runOperation(async () => {
      await this.select(item, includeUsername);
      this.message.set('Selected for synchronization. Choose Sync to Watch to transfer it.');
    });
  }

  async send(item: VaultItem, includeUsername = false): Promise<boolean> {
    return this.runOperation(async () => {
      await this.select(item, includeUsername);
      await this.syncSnapshot();
    });
  }

  async remove(entryId: string): Promise<boolean> {
    return this.runOperation(async () => {
      await this.selections.remove(entryId);
      if (this.pendingRemoval()) await this.syncSnapshot();
      else this.message.set('Removed from the phone selection.');
    });
  }

  isSelected(entryId: string): boolean {
    return this.selections.contains(entryId);
  }

  readonly username = watchVaultUsername;

  async sync(): Promise<boolean> {
    return this.runOperation(() => this.syncSnapshot());
  }

  private async syncSnapshot(): Promise<void> {
    this.requireUnlocked();
    const selected = this.selectedItems();
    if (selected.length !== this.selections.entryIds().length) {
      throw new Error('The selected credentials are still loading. Reopen Watch Vault and retry.');
    }
    if (selected.length || !this.pendingRemoval()) this.requireEnabled();
    this.requireAndroid();
    const entries = selected.map((item) => this.transferEntry(item));
    if (entries.length > this.selections.maxEntries) throw new Error('Watch Vault limit exceeded.');
    await this.selections.markSyncRequired(entries.map((entry) => entry.id));
    const result = await this.native.sync({ entries, pinRequired: this.selections.pinEnabled() });
    if (!result.success || result.nodeCount <= 0 || result.count !== entries.length) {
      throw new Error('The watches did not confirm this snapshot. Reconnect them and retry.');
    }
    await this.selections.markSynced(selected, new Date().toISOString());
    this.message.set(
      entries.length
        ? `Synchronization confirmed for ${entries.length} ${entries.length === 1 ? 'password' : 'passwords'}.`
        : 'The targeted watches confirmed the empty selection. Their synchronized copies were removed.',
    );
    await this.refreshStatus();
  }

  async setIntegrationEnabled(enabled: boolean): Promise<void> {
    await this.runOperation(async () => {
      await this.selections.setIntegrationEnabled(enabled);
      this.message.set(
        enabled
          ? 'Wear OS integration enabled.'
          : 'Wear OS integration disabled. Use Clear Watch Vault to remove existing watch copies.',
      );
    });
  }

  async setPinEnabled(enabled: boolean): Promise<boolean> {
    return this.runOperation(async () => {
      await this.selections.setPinEnabled(enabled);
      if (this.selections.integrationEnabled() && this.isAndroid()) await this.syncSnapshot();
    });
  }

  async clearWatch(): Promise<void> {
    await this.runOperation(async () => {
      this.requireAndroid();
      await this.selections.markSyncRequired();
      const result = await this.native.clear();
      if (!result.success || result.nodeCount <= 0) {
        throw new Error('The watches did not confirm the clear. Reconnect them and retry.');
      }
      await this.selections.markSynced([], new Date().toISOString(), true);
      this.message.set('The targeted watches confirmed removal of their synchronized copies.');
      await this.refreshStatus();
    });
  }

  async resetPairing(): Promise<void> {
    await this.runOperation(async () => {
      this.requireAndroid();
      await this.native.reset();
      await this.selections.markSyncRequired();
      this.message.set('Phone-side watch trust was reset. Sync again to reconnect securely.');
      await this.refreshStatus();
    });
  }

  async forgetOfflineWatches(watchIds: readonly string[]): Promise<void> {
    await this.runOperation(async () => {
      this.requireUnlocked();
      this.requireAndroid();
      const result = await this.native.forgetOffline({ watchIds });
      if (result.forgottenCount !== watchIds.length || !watchIds.length) {
        throw new Error('The offline watch list changed. Refresh Watch Vault and try again.');
      }
      await this.selections.markSyncRequired();
      this.message.set(
        'Offline watches forgotten on this phone. Their copies remain on those watches.',
      );
      await this.refreshStatus();
    });
  }

  async refreshStatus(): Promise<void> {
    if (!this.isAndroid()) return;
    try {
      this.status.set(await this.native.getStatus());
    } catch {
      this.status.set({
        available: true,
        connected: false,
        nodeCount: 0,
        pairedNodeCount: 0,
        connectionHint: 'Watch status is unavailable. Check Google Play services and refresh.',
      });
    }
  }

  private transferEntry(item: VaultItem): WatchTransferEntry {
    return {
      id: item.id,
      title: item.title,
      username: this.selections.usernameEntryIds().includes(item.id) ? this.username(item) : '',
      password: watchVaultPassword(item),
      updatedAt: item.updatedAt,
    };
  }

  private async select(item: VaultItem, includeUsername: boolean): Promise<void> {
    this.requireUnlocked();
    this.requireEnabled();
    if (!watchVaultPassword(item)) throw new Error('This item does not contain a password.');
    await this.selections.add(item.id, includeUsername && Boolean(this.username(item)));
  }

  private async runOperation(work: () => Promise<void>): Promise<boolean> {
    if (this.busy()) return false;
    this.busy.set(true);
    this.failed.set(false);
    this.message.set('');
    try {
      await work();
      return true;
    } catch (error: unknown) {
      this.failed.set(true);
      this.message.set(
        error instanceof Error ? error.message : 'The Watch Vault operation failed. Try again.',
      );
      await this.refreshStatus();
      return false;
    } finally {
      this.busy.set(false);
    }
  }

  isAndroid(): boolean {
    return Capacitor.getPlatform() === 'android';
  }

  private requireUnlocked(): void {
    if (!this.auth.isUnlocked()) {
      throw new Error('Unlock the phone vault before synchronizing credentials.');
    }
  }

  private requireEnabled(): void {
    if (!this.selections.integrationEnabled()) {
      throw new Error('Wear OS integration is disabled. Enable it in Settings first.');
    }
  }

  private requireAndroid(): void {
    if (!this.isAndroid()) {
      throw new Error('Watch synchronization is available in the Android app.');
    }
  }
}
