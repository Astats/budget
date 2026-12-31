import { afterEach, describe, expect, it, vi } from 'vitest';

import { leaveTo, reloadWhenRestored } from './navigation';

const location = { assign: vi.fn(), reload: vi.fn() };

function showPage(persisted: boolean) {
  window.dispatchEvent(Object.assign(new Event('pageshow'), { persisted }));
}

describe('navigation', () => {
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('leaves with a full page load', () => {
    vi.stubGlobal('location', location);
    leaveTo('/oauth2/authorization/keycloak');
    expect(location.assign).toHaveBeenCalledWith('/oauth2/authorization/keycloak');
  });

  it('reloads only a page restored by the back button, until stopped', () => {
    vi.stubGlobal('location', location);
    const stop = reloadWhenRestored();

    showPage(false);
    expect(location.reload).not.toHaveBeenCalled();
    showPage(true);
    expect(location.reload).toHaveBeenCalledOnce();
    stop();
    showPage(true);
    expect(location.reload).toHaveBeenCalledOnce();
  });
});
