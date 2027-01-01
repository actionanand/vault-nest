import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { WatchVaultService } from '../../core/services/watch-vault.service';
import { WatchVault } from './watch-vault';

describe('Watch Vault page', () => {
  const message = signal('');
  const pendingRemoval = signal(true);
  const busy = signal(false);
  const sync = vi.fn(() => message.set('The watches confirmed the empty selection.'));

  beforeEach(() => {
    message.set('');
    pendingRemoval.set(true);
    busy.set(false);
    sync.mockClear();
    TestBed.configureTestingModule({
      imports: [WatchVault],
      providers: [
        provideRouter([]),
        {
          provide: WatchVaultService,
          useValue: {
            initialise: vi.fn(),
            status: signal({ available: true, connected: true, nodeCount: 1, pairedNodeCount: 1 }),
            selections: {
              entryIds: signal([]),
              integrationEnabled: signal(true),
              lastSyncedAt: signal(null),
              maxEntries: 5,
            },
            selectedItems: signal([]),
            availableItems: signal([]),
            busy,
            failed: signal(false),
            pendingRemoval,
            syncRequired: pendingRemoval,
            canSync: () => !busy() && pendingRemoval(),
            message,
            sync,
          },
        },
      ],
    });
  });

  it('allows retry with no selected passwords and shows the latest operation result', async () => {
    message.set('Selected for synchronization.');
    const fixture = TestBed.createComponent(WatchVault);
    await fixture.whenStable();
    const page = fixture.nativeElement as HTMLElement;
    const button = page.querySelector<HTMLButtonElement>('.connection-actions .primary-button')!;
    expect(page.textContent).toContain('Pending removal');
    expect(button.disabled).toBe(false);
    button.click();
    await fixture.whenStable();
    expect(sync).toHaveBeenCalledOnce();
    expect(page.querySelector('.toast')?.textContent).toContain('confirmed the empty selection');
    expect(page.querySelector('.toast')?.textContent).not.toContain('Selected for synchronization');
  });

  it('disables sync while a request is in progress', async () => {
    busy.set(true);
    const fixture = TestBed.createComponent(WatchVault);
    await fixture.whenStable();
    const page = fixture.nativeElement as HTMLElement;
    const button = page.querySelector<HTMLButtonElement>('.connection-actions .primary-button')!;
    expect(button.disabled).toBe(true);
    expect(button.textContent).toContain('Syncing');
  });
});
