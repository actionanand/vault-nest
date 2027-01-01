import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Capacitor } from '@capacitor/core';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DEFAULT_PREFERENCES, type VaultItem, type VaultPreferences } from '../models/vault.models';
import { StorageEngine } from '../storage/storage-engine';
import { AuthStore } from './auth.store';
import { VaultStore } from './vault.store';
import { WatchVaultSelectionStore } from './watch-vault-selection.store';
import { WATCH_VAULT_NATIVE, WatchVaultService } from './watch-vault.service';

const native = {
  sync: vi.fn(),
  clear: vi.fn(),
  getStatus: vi.fn(),
  forgetOffline: vi.fn(),
};

describe('WatchVaultService', () => {
  const item: VaultItem = {
    id: 'test-entry',
    type: 'LOGIN',
    title: 'QA login',
    icon: 'key',
    notes: '',
    labels: [],
    favourite: false,
    archived: false,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    fields: [
      {
        id: 'test-password',
        label: 'Password',
        value: 'Synthetic fixture',
        type: 'PASSWORD',
        sensitive: true,
      },
    ],
  };
  const items = signal<readonly VaultItem[]>([]);
  const unlocked = signal(true);
  let preferences: VaultPreferences;
  let service: WatchVaultService;

  async function openVault(): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        { provide: WATCH_VAULT_NATIVE, useValue: native },
        { provide: AuthStore, useValue: { isUnlocked: unlocked } },
        { provide: VaultStore, useValue: { items, activeItems: items } },
        {
          provide: StorageEngine,
          useValue: {
            getPreferences: async () => preferences,
            savePreferences: async (next: VaultPreferences) => {
              preferences = next;
            },
          },
        },
      ],
    });
    service = TestBed.inject(WatchVaultService);
    await service.initialise();
  }

  beforeEach(async () => {
    vi.resetAllMocks();
    vi.spyOn(Capacitor, 'getPlatform').mockReturnValue('android');
    items.set([item]);
    unlocked.set(true);
    preferences = {
      ...DEFAULT_PREFERENCES,
      wearOsEnabled: true,
      watchVaultEntryIds: [item.id],
      watchVaultLastSyncedAt: item.updatedAt,
      watchVaultSyncedVersions: { [item.id]: item.updatedAt },
    };
    native.getStatus.mockResolvedValue({
      available: true,
      connected: true,
      nodeCount: 1,
      pairedNodeCount: 1,
    });
    await openVault();
  });

  afterEach(() => vi.restoreAllMocks());

  it('keeps a rejected sync pending and surfaces the native recovery message', async () => {
    native.sync.mockRejectedValue(new Error('The watch did not confirm the change.'));
    expect(await service.sync()).toBe(false);
    expect(service.syncRequired()).toBe(true);
    expect(preferences.watchVaultLastSyncedAt).toBe(item.updatedAt);
    expect(service.message()).toBe('The watch did not confirm the change.');
    expect(service.busy()).toBe(false);
  });

  it('records only the version sent before the watch acknowledgement', async () => {
    native.sync.mockImplementation(async () => {
      items.set([{ ...item, updatedAt: '2026-01-02T00:00:00Z' }]);
      return { success: true, count: 1, nodeCount: 1 };
    });
    expect(await service.sync()).toBe(true);
    expect(preferences.watchVaultSyncedVersions[item.id]).toBe(item.updatedAt);
    expect(service.syncRequired()).toBe(true);
  });

  it('retains phone selections when clearing the watch cannot be confirmed', async () => {
    native.clear.mockRejectedValue(new Error('Reconnect the watch and try again.'));
    await service.clearWatch();
    expect(preferences.watchVaultEntryIds).toEqual([item.id]);
    expect(preferences.watchVaultLastSyncedAt).toBe(item.updatedAt);
    expect(service.message()).toBe('Reconnect the watch and try again.');
  });

  it('forgets only the confirmed targets without claiming a new sync or remote erase', async () => {
    native.forgetOffline.mockResolvedValue({ forgottenCount: 1 });
    await service.forgetOfflineWatches(['offline-fixture']);
    expect(native.forgetOffline).toHaveBeenCalledWith({ watchIds: ['offline-fixture'] });
    expect(preferences.watchVaultEntryIds).toEqual([item.id]);
    expect(preferences.watchVaultLastSyncedAt).toBe(item.updatedAt);
    expect(service.syncRequired()).toBe(true);
    expect(service.message()).toContain('Their copies remain');
    expect(native.clear).not.toHaveBeenCalled();
  });

  it('restores a pending final removal after restart and sends an empty snapshot', async () => {
    native.sync.mockRejectedValueOnce(new Error('Watch disconnected.'));
    expect(await service.remove(item.id)).toBe(false);
    expect(preferences.watchVaultEntryIds).toEqual([]);
    expect(preferences.watchVaultLastSyncedAt).toBe(item.updatedAt);
    expect(service.pendingRemoval()).toBe(true);
    TestBed.resetTestingModule();
    await openVault();
    expect(service.pendingRemoval()).toBe(true);
    expect(service.canSync()).toBe(true);
    native.sync.mockResolvedValueOnce({ success: true, count: 0, nodeCount: 1 });
    expect(await service.sync()).toBe(true);
    expect(native.sync).toHaveBeenLastCalledWith({ entries: [], pinRequired: true });
    expect(preferences.watchVaultPossibleEntryIds).toEqual([]);
    expect(service.pendingRemoval()).toBe(false);
    expect(service.syncRequired()).toBe(false);
  });

  it('keeps partially delivered entries eligible for pending removal', async () => {
    const selection = TestBed.inject(WatchVaultSelectionStore);
    const another = { ...item, id: 'new-entry' };
    items.set([item, another]);
    native.sync.mockRejectedValue(new Error('A watch went offline.'));
    expect(await service.send(another)).toBe(false);
    expect(selection.possibleEntryIds()).toContain(another.id);
    expect(await service.remove(another.id)).toBe(false);
    expect(service.pendingRemoval()).toBe(true);
  });

  it.each([
    ['deleted', { ...item, deletedAt: item.updatedAt }],
    ['archived', { ...item, archived: true }],
    ['password removed', { ...item, fields: [] }],
  ] as const)('omits a %s credential from the next snapshot', async (_, changed) => {
    items.set([changed]);
    await service.selections.reconcile(items());
    expect(service.selectedItems()).toEqual([]);
    expect(service.pendingRemoval()).toBe(true);
    native.sync.mockResolvedValue({ success: true, count: 0, nodeCount: 1 });
    expect(await service.sync()).toBe(true);
    expect(native.sync).toHaveBeenCalledWith({ entries: [], pinRequired: true });
  });

  it('does not record success when no watch acknowledged', async () => {
    native.sync.mockResolvedValue({ success: true, count: 1, nodeCount: 0 });
    expect(await service.sync()).toBe(false);
    expect(preferences.watchVaultLastSyncedAt).toBe(item.updatedAt);
  });

  it('blocks repeated mutations while a snapshot is in flight', async () => {
    let confirm!: (result: { success: boolean; count: number; nodeCount: number }) => void;
    native.sync.mockReturnValue(
      new Promise((resolve) => {
        confirm = resolve;
      }),
    );
    const transfer = service.sync();
    await vi.waitFor(() => expect(native.sync).toHaveBeenCalledOnce());
    expect(await service.remove(item.id)).toBe(false);
    expect(await service.sync()).toBe(false);
    expect(preferences.watchVaultEntryIds).toEqual([item.id]);
    confirm({ success: true, count: 1, nodeCount: 1 });
    expect(await transfer).toBe(true);
  });

  it('transfers the configured phone capacity and refuses an additional selection', async () => {
    const maximum = service.selections.maxEntries;
    const fixtures = Array.from({ length: maximum + 1 }, (_, index) => ({
      ...item,
      id: `fixture-${index}`,
      title: `Account ${index + 1}`,
    }));
    items.set(fixtures);
    await service.selections.reconcile(items());
    for (const fixture of fixtures.slice(0, maximum)) {
      expect(await service.add(fixture)).toBe(true);
    }
    expect(await service.add(fixtures[maximum])).toBe(false);
    expect(service.message()).toContain(`up to ${maximum} passwords`);
    native.sync.mockResolvedValue({ success: true, count: maximum, nodeCount: 1 });
    expect(await service.sync()).toBe(true);
    expect(native.sync.mock.calls[0][0].entries).toHaveLength(maximum);
  });

  it('sends only the chosen fields and removes a previously shared username', async () => {
    const login: VaultItem = {
      ...item,
      notes: 'Phone-only notes',
      fields: [
        {
          id: 'email',
          label: 'Email',
          value: 'email@example.test',
          type: 'EMAIL',
          sensitive: false,
        },
        { id: 'user', label: 'Username', value: 'demo-user', type: 'USERNAME', sensitive: false },
        ...item.fields,
      ],
    };
    items.set([login]);
    native.sync.mockResolvedValue({ success: true, count: 1, nodeCount: 1 });
    const expected = {
      id: item.id,
      title: item.title,
      username: '',
      password: item.fields[0].value,
      updatedAt: item.updatedAt,
    };

    expect(service.syncRequired()).toBe(true);
    expect(await service.sync()).toBe(true);
    expect(native.sync.mock.lastCall?.[0].entries).toEqual([expected]);
    expect(service.syncRequired()).toBe(false);

    expect(await service.add(login, true)).toBe(true);
    expect(service.syncRequired()).toBe(true);
    TestBed.resetTestingModule();
    await openVault();
    expect(service.syncRequired()).toBe(true);
    expect(await service.sync()).toBe(true);
    expect(native.sync.mock.lastCall?.[0].entries).toEqual([
      { ...expected, username: 'demo-user' },
    ]);

    expect(await service.send(login, false)).toBe(true);
    expect(native.sync.mock.lastCall?.[0].entries).toEqual([expected]);
    expect(preferences.watchVaultUsernameEntryIds).toEqual([]);
    expect(service.syncRequired()).toBe(false);
  });

  it('never uses a separate email as a username', async () => {
    const login: VaultItem = {
      ...item,
      fields: [
        ...item.fields,
        {
          id: 'email',
          label: 'Email',
          value: 'email@example.test',
          type: 'EMAIL',
          sensitive: false,
        },
      ],
    };
    items.set([login]);
    native.sync.mockResolvedValue({ success: true, count: 1, nodeCount: 1 });
    expect(await service.send(login, true)).toBe(true);
    expect(native.sync.mock.lastCall?.[0].entries[0].username).toBe('');
    expect(preferences.watchVaultUsernameEntryIds).toEqual([]);
  });

  it('keeps existing watch entries when the phone vault locks or the selection is still loading', async () => {
    items.set([]);
    unlocked.set(false);
    await service.initialise();
    expect(service.canSync()).toBe(false);
    expect(await service.sync()).toBe(false);
    expect(preferences.watchVaultEntryIds).toEqual([item.id]);

    unlocked.set(true);
    expect(await service.sync()).toBe(false);
    expect(native.sync).not.toHaveBeenCalled();
    expect(preferences.watchVaultEntryIds).toEqual([item.id]);
  });
});
