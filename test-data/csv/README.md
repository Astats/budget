# CSV files for the import tests

Used by the backend and E2E tests (TEST_PLAN §4.5). Everything in them is invented: **never put a real export here**,
not even a shortened one. Git leaves the bytes as they are (`.gitattributes`).

- `monefy-*.csv` have the format of the Monefy app (BUILD_PLAN §4.4.1), all others our own (§4.4).
- `xss-payloads.csv` differs from the file in IWA-2: a payload that runs sets `window.xss`, which E2E tests look for.
- Files that are too large or have too many rows are made by the tests.
