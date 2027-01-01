# Account exports for the restore tests

`v1.json` is a file of version 1 (BUILD_PLAN §4.5). **Never change it**: users keep their exports, so every later version of
the app must restore it as it is (TEST_PLAN §4.5). A new version of the format gets a file of its own. Everything in it is
invented: never put a real export here.
