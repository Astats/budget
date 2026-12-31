# 0019 — The service worker stores the app, never its data

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 2.6 PWA shell and production build

## Context

The plan asks for an installable app that shows an offline screen without a network, never old data (N1). It
leaves open what happens to a half-filled form when the connection drops, how a new version replaces a
running one, and what "initial JS" in the budget of 250 KB means. `workbox-build` 7.4.1 also needs a package
version that our `trustPolicy` refuses.

## Options considered

When the connection is lost:

| Option | Pros | Cons |
|---|---|---|
| **Hide the app behind the offline screen** | A form keeps its content; the session timer goes on | The data stays in memory, though not on the screen |
| Replace the app by the offline screen | Nothing is left | A tunnel on the train costs the user what they typed |

When a new version is there:

| Option | Pros | Cons |
|---|---|---|
| **Ask, then reload** | Nothing typed is lost | Old versions run for longer |
| Reload at once (`autoUpdate`) | Everyone has the new version soon | Reloads in the middle of typing |

## Decision

- **The service worker stores the files of the build and nothing else.** There is no runtime caching. Paths
  of the backend always go to the network.
- **The offline screen is a modal dialog over a hidden app.** One of the app's own dialogs may be open, and only a
  newer dialog can be used on top of it. TanStack Query decides what "offline" means, so the screen disappears when
  the paused requests continue.
- **A new version waits for the user.** It takes over in all tabs at once, but only the tab where the user agreed
  reloads. The others ask again.
- **Every page except the dashboard is a file of its own.** The budget counts the scripts that `index.html`
  names. `pnpm check` measures it and checks the content of the build.
- **A missing file under `/assets` is a 404 that nobody stores.** Before, Caddy answered with `index.html`, which a
  browser would have kept under the name of a script for a year.
- **`@trickfilm400/rollup-plugin-off-main-thread` is pinned to 4.0.0**, which has provenance. The version Workbox asks
  for, 3.0.0-pre1, was published by hand after one with provenance. An exception in `trustPolicy` would have
  accepted exactly what it is there to refuse.
- **Workbox gets `glob` 15 instead of 11**, for which OSV-Scanner reports vulnerabilities. It uses it only to list the files
  of the build, and the service worker comes out with the same code and the same files.

## Consequences

- **A change of the security headers alone doesn't reach browsers that have the service worker.** It stores
  `index.html` with its headers, and fetches it again only when its content changes. Release a new build
  together with a new CSP.
- CloudFront (Step 6.5) needs the same rule for missing files under `/assets`.
- The API must keep working with the previous version of the app, which can run until the user agrees or closes all tabs.
- The first visit downloads the whole app in the background, about 460 KB.
- "Offline" is what the browser says. With a network but without the server, the user sees an error with "Try again".
- Browsers install a service worker only if they trust the certificate. Locally that needs Caddy's root (README).
- To remove a broken service worker from all browsers, release a build with `selfDestroying: true`.
- Remove the pins when Workbox asks for such versions itself.

## Learn more

- [MDN — Service Worker API](https://developer.mozilla.org/en-US/docs/Web/API/Service_Worker_API)
- [Workbox — Precaching](https://developer.chrome.com/docs/workbox/modules/workbox-precaching)
- [Vite PWA — Prompt for update](https://vite-pwa-org.netlify.app/guide/prompt-for-update.html)
- [TanStack Query — Network mode](https://tanstack.com/query/latest/docs/framework/react/guides/network-mode)
