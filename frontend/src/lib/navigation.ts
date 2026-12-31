/** Leaves the SPA with a full page load. A function of its own because jsdom can't navigate. */
export function leaveTo(url: string): void {
  window.location.assign(url);
}

/**
 * Browsers keep the last page alive for the back button (bfcache), including what it showed. Load it
 * again instead, so that going back after signing out asks the server who is signed in.
 */
export function reloadWhenRestored(): () => void {
  const onPageShow = (event: PageTransitionEvent) => {
    if (event.persisted) window.location.reload();
  };
  window.addEventListener('pageshow', onPageShow);
  return () => {
    window.removeEventListener('pageshow', onPageShow);
  };
}
