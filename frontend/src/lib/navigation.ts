/** Leaves the SPA with a full page load. A function of its own because jsdom can't navigate. */
export function leaveTo(url: string): void {
  window.location.assign(url);
}

/** Loads the page again, with the current version of the app. */
export function reloadPage(): void {
  window.location.reload();
}

/**
 * Browsers keep the last page alive for the back button (bfcache), including what it showed. Load it
 * again instead, so that going back after signing out asks the server who is signed in.
 */
export function reloadWhenRestored(): () => void {
  const onPageShow = (event: PageTransitionEvent) => {
    if (event.persisted) reloadPage();
  };
  window.addEventListener('pageshow', onPageShow);
  return () => {
    window.removeEventListener('pageshow', onPageShow);
  };
}
