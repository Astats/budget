// Runs the backend Gradle wrapper with the given arguments on any OS: `node scripts/gradlew.mjs test`.
import path from 'node:path';

import { GRADLEW, ROOT, run } from './run.mjs';

process.exit(
  run(GRADLEW, ['--console=plain', ...process.argv.slice(2)], { cwd: path.join(ROOT, 'backend') }),
);
