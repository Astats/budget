import { expect, type Locator, type Page } from '@playwright/test';

import { IDP_ORIGIN } from '../config.ts';
import type { TestUser } from '../fixtures/users.ts';

/** Signing in and out, including Keycloak's own pages. */
export class SessionPage {
  readonly signInLink: Locator;
  readonly signOutButton: Locator;
  readonly dashboardHeading: Locator;

  constructor(private readonly page: Page) {
    this.signInLink = page.getByRole('link', { name: 'Sign in' });
    this.signOutButton = page.getByRole('button', { name: 'Sign out' });
    this.dashboardHeading = page.getByRole('heading', { level: 1, name: 'Dashboard' });
  }

  async signIn(user: TestUser): Promise<void> {
    await this.page.goto('/');
    await this.signInLink.click();
    await this.fillKeycloakForm(user);
    await expect(this.dashboardHeading).toBeVisible();
  }

  async fillKeycloakForm(user: TestUser): Promise<void> {
    await this.page.waitForURL(`${IDP_ORIGIN}/**`);
    await this.page.getByLabel(/username/i).fill(user.username);
    await this.page.getByRole('textbox', { name: 'Password' }).fill(user.password);
    await this.page.getByRole('button', { name: 'Sign In' }).click();
  }

  async signOut(): Promise<void> {
    await this.signOutButton.click();
    // Keycloak asks, because the logout URL carries no token (ADR 0009).
    await this.page.waitForURL(`${IDP_ORIGIN}/**`);
    await this.page.getByRole('button', { name: 'Logout' }).click();
    await this.page.waitForURL('**/signed-out');
  }
}
