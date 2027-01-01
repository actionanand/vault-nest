import { DatePipe } from '@angular/common';
import {
  Component,
  ElementRef,
  Injector,
  OnInit,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { VaultItem } from '../../core/models/vault.models';
import { WatchVaultService } from '../../core/services/watch-vault.service';
import { AppIcon } from '../../shared/components/app-icon';
import { ConfirmationDialog } from '../../shared/components/confirmation-dialog';

@Component({
  selector: 'app-watch-vault',
  imports: [DatePipe, FormsModule, RouterLink, AppIcon, ConfirmationDialog],
  templateUrl: './watch-vault.html',
  styleUrl: './watch-vault.scss',
  host: { '(document:keydown.escape)': 'closeOverlays()' },
})
export class WatchVault implements OnInit {
  private readonly injector = inject(Injector);
  private readonly addButton = viewChild<ElementRef<HTMLButtonElement>>('addButton');
  private readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');
  readonly watchVault = inject(WatchVaultService);
  readonly selectorOpen = signal(false);
  readonly clearOpen = signal(false);
  readonly resetOpen = signal(false);
  readonly watchesToForget = signal<readonly string[]>([]);
  readonly query = signal('');
  readonly filteredItems = computed(() => {
    const query = this.query().trim().toLocaleLowerCase();
    return this.watchVault
      .availableItems()
      .filter((item) => !query || item.title.toLocaleLowerCase().includes(query));
  });

  async ngOnInit(): Promise<void> {
    await this.watchVault.initialise();
  }

  async add(item: VaultItem): Promise<void> {
    if (await this.watchVault.add(item)) {
      if (this.watchVault.selections.entryIds().length >= this.watchVault.selections.maxEntries) {
        this.closeSelector();
      } else {
        this.searchInput()?.nativeElement.focus();
      }
    }
  }

  async remove(item: VaultItem): Promise<void> {
    await this.watchVault.remove(item.id);
  }

  async setUsernameSharing(item: VaultItem, input: HTMLInputElement): Promise<void> {
    await this.watchVault.add(item, input.checked);
    input.checked = this.watchVault.selections.usernameEntryIds().includes(item.id);
  }

  openSelector(): void {
    if (this.watchVault.busy() || !this.watchVault.selections.integrationEnabled()) return;
    if (this.watchVault.selections.entryIds().length >= this.watchVault.selections.maxEntries) {
      this.watchVault.message.set(
        `Watch Vault can sync up to ${this.watchVault.selections.maxEntries} passwords. Remove one before adding another.`,
      );
      return;
    }
    this.query.set('');
    this.selectorOpen.set(true);
    afterNextRender(() => this.searchInput()?.nativeElement.focus(), { injector: this.injector });
  }

  closeSelector(): void {
    if (!this.selectorOpen()) return;
    this.selectorOpen.set(false);
    this.addButton()?.nativeElement.focus();
  }

  keepSelectorFocus(event: Event): void {
    if (
      !(event instanceof KeyboardEvent) ||
      event.key !== 'Tab' ||
      !(event.currentTarget instanceof HTMLElement)
    ) {
      return;
    }
    const controls = event.currentTarget.querySelectorAll<HTMLElement>(
      'button:not(:disabled), input:not(:disabled)',
    );
    const first = controls.item(0);
    const last = controls.item(controls.length - 1);
    if (event.shiftKey && event.target === first) {
      event.preventDefault();
      last?.focus();
    } else if (!event.shiftKey && event.target === last) {
      event.preventDefault();
      first?.focus();
    }
  }

  closeOverlays(): void {
    this.closeSelector();
    this.clearOpen.set(false);
    this.resetOpen.set(false);
    this.watchesToForget.set([]);
  }

  async confirmClear(): Promise<void> {
    await this.watchVault.clearWatch();
    this.clearOpen.set(false);
  }

  async confirmReset(): Promise<void> {
    await this.watchVault.resetPairing();
    this.resetOpen.set(false);
  }

  async confirmForget(): Promise<void> {
    await this.watchVault.forgetOfflineWatches(this.watchesToForget());
    this.watchesToForget.set([]);
  }
}
