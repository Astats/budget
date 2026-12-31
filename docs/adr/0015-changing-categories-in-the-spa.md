# 0015 — How the SPA changes categories

- **Status:** accepted
- **Date:** 2026-12-31
- **Step:** 2.2 Categories UI

## Context

Changing or deleting a category needs its `ETag`, but list items carry no version (ADR 0010). Only the server
knows whether transactions use a category. Moving a category sends the complete order of its kind, and users click
"up" several times in a row.

## Options considered

For the version:

| Option | Pros | Cons |
|---|---|---|
| Add `version` to list items | No extra request | A larger contract for a rare need |
| Fetch the category when the user presses "Save" | Simple | Accepts any version, so it overwrites changes the user never saw |
| **Fetch it when the dialog opens** | Protects what is on the screen | "Save" is disabled until the answer arrives |

For the order:

| Option | Pros | Cons |
|---|---|---|
| Wait for the server after each move | Never shows a wrong order | Slow; quick clicks are lost |
| **Change the list at once, send one after the other** | Immediate; the last order wins | Must be undone when it fails |

## Decision

- The dialog shows the list's values at once and fetches the category in the background. That answer is never
  cached. A 412 offers "Reload", which discards the user's input, as in Settings.
- Deleting is simply tried. Only a 409 `category-in-use` leads to the question where to move the transactions. The
  move and the deletion are two requests. If the second fails, repeating both does no harm.
- A move changes the cached list immediately. A mutation `scope` sends the orders in sequence, and only the last
  one reloads the list. If one fails, the reload brings back the server's order.
- Restoring has its own list of deleted categories instead of an "Undo" message that disappears.
- Dialogs are native modal `<dialog>` elements. Moving buttons at the ends are `aria-disabled`, not `disabled`,
  because a disabled button loses the keyboard focus.

## Consequences

- After any change, also a failed one, the lists are loaded again.
- When transactions are cached (from Step 2.3), moving them with a category must refresh those queries too.
- jsdom has no modal dialogs, so focus behaviour is only tested end to end.

## Learn more

- [TanStack Query — Optimistic updates](https://tanstack.com/query/latest/docs/framework/react/guides/optimistic-updates)
- [TanStack Query — Mutation scopes](https://tanstack.com/query/latest/docs/framework/react/guides/mutations#mutation-scopes)
- [MDN — The dialog element](https://developer.mozilla.org/en-US/docs/Web/HTML/Reference/Elements/dialog)
