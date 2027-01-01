import { Service, inject, signal } from '@angular/core';
import { environment } from '../../../environments/environment';
import { DEFAULT_PREFERENCES, type VaultItem, type VaultPreferences } from '../models/vault.models';
import { StorageEngine } from '../storage/storage-engine';

export function watchVaultPassword(item: VaultItem): string {
  return item.fields.find((field) => field.type === 'PASSWORD' && field.value.trim())?.value ?? '';
}

export function watchVaultUsername(item: VaultItem): string {
  return item.fields.find((field) => field.type === 'USERNAME' && field.value.trim())?.value ?? '';
}

@Service()
export class WatchVaultSelectionStore {
  private readonly storage = inject(StorageEngine);
  readonly maxEntries = environment.watchVaultMaxEntries;
  readonly integrationEnabled = signal(false);
  readonly pinEnabled = signal(true);
  readonly entryIds = signal<readonly string[]>([]);
  readonly usernameEntryIds = signal<readonly string[]>([]);
  readonly lastSyncedAt = signal<string | null>(null);
  readonly syncedVersions = signal<Readonly<Record<string, string>>>({});
  readonly syncPending = signal(false);
  readonly possibleEntryIds = signal<readonly string[]>([]);
  private loading?: Promise<void>;
  private writing = Promise.resolve();

  load(): Promise<void> {
    this.loading ??= this.preferences()
      .then((preferences) => {
        this.integrationEnabled.set(preferences.wearOsEnabled);
        this.pinEnabled.set(preferences.wearOsPinEnabled);
        this.entryIds.set(this.unique(preferences.watchVaultEntryIds).slice(0, this.maxEntries));
        this.usernameEntryIds.set(
          this.unique(preferences.watchVaultUsernameEntryIds).filter((id) => this.contains(id)),
        );
        this.lastSyncedAt.set(preferences.watchVaultLastSyncedAt ?? null);
        this.syncedVersions.set(preferences.watchVaultSyncedVersions ?? {});
        this.possibleEntryIds.set(
          this.unique(preferences.watchVaultPossibleEntryIds ?? Object.keys(this.syncedVersions())),
        );
        this.syncPending.set(
          preferences.watchVaultSyncPending === true ||
            (preferences.watchVaultUsernameEntryIds === undefined &&
              this.possibleEntryIds().length > 0),
        );
      })
      .catch((error: unknown) => {
        this.loading = undefined;
        throw error;
      });
    return this.loading;
  }

  contains(entryId: string): boolean {
    return this.entryIds().includes(entryId);
  }

  async setIntegrationEnabled(enabled: boolean): Promise<void> {
    await this.load();
    this.integrationEnabled.set(enabled);
    await this.persist();
  }

  async setPinEnabled(enabled: boolean): Promise<void> {
    await this.load();
    if (this.pinEnabled() === enabled) return;
    this.pinEnabled.set(enabled);
    await this.markSyncRequired();
  }

  async add(entryId: string, includeUsername = false): Promise<void> {
    await this.load();
    if (!this.contains(entryId)) {
      if (this.entryIds().length >= this.maxEntries) {
        throw new Error(
          `Watch Vault can sync up to ${this.maxEntries} passwords. Remove one before adding another.`,
        );
      }
      this.entryIds.update((ids) => [...ids, entryId]);
    }
    if (this.usernameEntryIds().includes(entryId) !== includeUsername) {
      this.usernameEntryIds.update((ids) =>
        includeUsername ? [...ids, entryId] : ids.filter((id) => id !== entryId),
      );
      this.syncPending.set(true);
    }
    await this.persist();
  }

  async remove(entryId: string): Promise<void> {
    await this.load();
    if (!this.contains(entryId)) return;
    this.entryIds.update((ids) => ids.filter((id) => id !== entryId));
    this.usernameEntryIds.update((ids) => ids.filter((id) => id !== entryId));
    await this.persist();
  }

  async markSyncRequired(attemptedIds: readonly string[] = []): Promise<void> {
    await this.load();
    this.syncPending.set(true);
    this.possibleEntryIds.update((ids) => this.unique([...ids, ...attemptedIds]));
    await this.persist();
  }

  async reconcile(items: readonly VaultItem[]): Promise<void> {
    await this.load();
    const activeIds = new Set(
      items
        .filter(
          (item) => !item.deletedAt && !item.archived && !item.template && watchVaultPassword(item),
        )
        .map((item) => item.id),
    );
    const next = this.entryIds().filter((id) => activeIds.has(id));
    if (next.length === this.entryIds().length) return;
    this.entryIds.set(next);
    this.usernameEntryIds.update((ids) => ids.filter((id) => activeIds.has(id)));
    await this.persist();
  }

  needsSync(items: readonly VaultItem[]): boolean {
    const versions = this.syncedVersions();
    const selected = items.filter((item) => this.contains(item.id) && watchVaultPassword(item));
    return (
      this.syncPending() ||
      selected.length !== Object.keys(versions).length ||
      selected.some((item) => versions[item.id] !== item.updatedAt)
    );
  }

  async markSynced(items: readonly VaultItem[], syncedAt: string, deselect = false): Promise<void> {
    const versions = Object.fromEntries(items.map((item) => [item.id, item.updatedAt]));
    const ids = Object.keys(versions);
    await this.persist({
      ...(deselect ? { watchVaultEntryIds: [], watchVaultUsernameEntryIds: [] } : {}),
      watchVaultLastSyncedAt: syncedAt,
      watchVaultSyncedVersions: versions,
      watchVaultPossibleEntryIds: ids,
      watchVaultSyncPending: false,
    });
    if (deselect) {
      this.entryIds.set([]);
      this.usernameEntryIds.set([]);
    }
    this.syncedVersions.set(versions);
    this.lastSyncedAt.set(syncedAt);
    this.possibleEntryIds.set(ids);
    this.syncPending.set(false);
  }

  private persist(confirmed: Partial<VaultPreferences> = {}): Promise<void> {
    const write = this.writing
      .catch(() => undefined)
      .then(async () => {
        const preferences = await this.preferences();
        await this.storage.savePreferences({
          ...preferences,
          wearOsEnabled: this.integrationEnabled(),
          wearOsPinEnabled: this.pinEnabled(),
          watchVaultEntryIds: this.entryIds(),
          watchVaultUsernameEntryIds: this.usernameEntryIds(),
          watchVaultLastSyncedAt: this.lastSyncedAt() ?? undefined,
          watchVaultSyncedVersions: this.syncedVersions(),
          watchVaultSyncPending: this.syncPending(),
          watchVaultPossibleEntryIds: this.possibleEntryIds(),
          ...confirmed,
        });
      });
    this.writing = write;
    return write;
  }

  private async preferences(): Promise<VaultPreferences> {
    return { ...DEFAULT_PREFERENCES, ...((await this.storage.getPreferences()) ?? {}) };
  }

  private unique(values: readonly string[] | undefined): readonly string[] {
    return [...new Set((values ?? []).filter((value) => typeof value === 'string' && value))];
  }
}
