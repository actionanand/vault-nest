import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { App } from './app';
import { AuthStore } from './core/services/auth.store';
import { ThemeService } from './core/services/theme.service';
import { CredentialNotificationService } from './core/services/credential-notification.service';
import { StorageEngine } from './core/storage/storage-engine';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter([]),
        {
          provide: AuthStore,
          useValue: { initialise: () => Promise.resolve(), status: () => 'LOCKED' },
        },
        { provide: ThemeService, useValue: { initialise: () => Promise.resolve() } },
        {
          provide: CredentialNotificationService,
          useValue: { initialise: () => Promise.resolve() },
        },
        { provide: StorageEngine, useValue: { getPreferences: () => Promise.resolve(null) } },
      ],
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(App);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it('should provide the application router outlet', async () => {
    const fixture = TestBed.createComponent(App);
    await fixture.whenStable();
    const compiled = fixture.nativeElement as HTMLElement;
    expect(compiled.querySelector('router-outlet')).toBeTruthy();
  });
});
