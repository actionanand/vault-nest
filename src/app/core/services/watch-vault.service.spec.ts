import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Capacitor } from '@capacitor/core';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { VaultItem } from '../models/vault.models';
import { VaultStore } from './vault.store';
import { WatchVaultSelectionStore } from './watch-vault-selection.store';
import { WATCH_VAULT_NATIVE, WatchVaultService } from './watch-vault.service';

const native = {
  sync: vi.fn(),
  clear: vi.fn(),
  getStatus: vi.fn(),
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
  const activeItems = signal<readonly VaultItem[]>([]);
  const markSynced = vi.fn();
  const clear = vi.fn();
  let service: WatchVaultService;

  beforeEach(() => {
    vi.resetAllMocks();
    vi.spyOn(Capacitor, 'getPlatform').mockReturnValue('android');
    activeItems.set([item]);
    native.getStatus.mockResolvedValue({
      available: true,
      connected: true,
      nodeCount: 1,
      pairedNodeCount: 1,
    });
    TestBed.configureTestingModule({
      providers: [
        { provide: WATCH_VAULT_NATIVE, useValue: native },
        { provide: VaultStore, useValue: { activeItems } },
        {
          provide: WatchVaultSelectionStore,
          useValue: {
            entryIds: signal([item.id]),
            integrationEnabled: signal(true),
            pinEnabled: signal(true),
            maxEntries: 5,
            markSynced,
            clear,
          },
        },
      ],
    });
    service = TestBed.inject(WatchVaultService);
  });

  afterEach(() => vi.restoreAllMocks());

  it('keeps a rejected sync pending and surfaces the native recovery message', async () => {
    native.sync.mockRejectedValue(new Error('The watch did not confirm the change.'));
    expect(await service.sync()).toBe(false);
    expect(markSynced).not.toHaveBeenCalled();
    expect(service.message()).toBe('The watch did not confirm the change.');
    expect(service.busy()).toBe(false);
  });

  it('records only the version sent before the watch acknowledgement', async () => {
    native.sync.mockImplementation(async () => {
      activeItems.set([{ ...item, updatedAt: '2026-01-02T00:00:00Z' }]);
      return { success: true, count: 1, nodeCount: 1 };
    });
    expect(await service.sync()).toBe(true);
    expect(markSynced).toHaveBeenCalledWith([item], expect.any(String));
  });

  it('retains phone selections when clearing the watch cannot be confirmed', async () => {
    native.clear.mockRejectedValue(new Error('Reconnect the watch and try again.'));
    await service.clearWatch();
    expect(clear).not.toHaveBeenCalled();
    expect(service.message()).toBe('Reconnect the watch and try again.');
  });
});
