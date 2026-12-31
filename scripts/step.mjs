// `pnpm step [n.m]`: prints only what an agent needs to start a build step, instead of the whole of
// BUILD_PLAN.md and TEST_PLAN.md. Without a number it picks the first open item of the tracker.
import { readFileSync } from 'node:fs';
import path from 'node:path';

import { ROOT } from './run.mjs';

const read = (file) => readFileSync(path.join(ROOT, file), 'utf8').split(/\r?\n/);
const plan = read('BUILD_PLAN.md');
const tests = read('TEST_PLAN.md');

function fail(message) {
  console.error(message);
  process.exit(1);
}

/** Lines [start, end) of the section whose heading matches; it ends at a heading of the same or a higher level. */
function section(lines, heading, file) {
  const start = lines.findIndex((line) => heading.test(line));
  if (start < 0) fail(`${file}: no heading matches ${heading}. Did the format change?`);
  const level = lines[start].match(/^#+/)[0].length;
  const length = lines.slice(start + 1).findIndex((line) => {
    const next = line.match(/^(#+) /);
    return next !== null && next[1].length <= level;
  });
  return { start, end: length < 0 ? lines.length : start + 1 + length };
}

const text = (lines, { start, end }) => lines.slice(start, end).join('\n').trim();

/** Tracker items: a `- [ ]` line plus its indented continuation lines. */
function trackerItems() {
  const { start, end } = section(plan, /^## 10\. /, 'BUILD_PLAN.md');
  const items = [];
  for (const line of plan.slice(start, end)) {
    if (/^- \[[ x]\] /.test(line)) items.push([line]);
    else if (/^\s+\S/.test(line) && items.length > 0) items.at(-1).push(line);
  }
  return items.map((lines) => lines.join('\n'));
}

const items = trackerItems();
const requested = process.argv[2];
if (requested !== undefined && !/^\d+\.\d+$/.test(requested)) fail('Usage: pnpm step [n.m]');

const isOpen = (item) => item.startsWith('- [ ]');
const item =
  requested === undefined
    ? items.find((i) => isOpen(i) && !i.includes('⏸'))
    : items.find((i) => i.slice(6).startsWith(`${requested} `));
if (item === undefined) {
  fail(requested === undefined ? 'No open item in the tracker.' : `No step ${requested} in the tracker.`);
}

const blocked = items.filter((i) => isOpen(i) && i.includes('⏸'));
if (blocked.length > 0) console.log(`# Blocked items\n\n${blocked.join('\n')}\n`);
console.log(`# Tracker\n\n${item}\n`);

// Milestones ("🏁 M1 tagged") and gates ("Gate: ... approved") have no step section.
const step = item.slice(6).match(/^(\d+)\.\d+/);
if (step === null) {
  console.log('This is a milestone or a gate, not a step: see BUILD_PLAN.md §8 and TEST_PLAN.md §8.');
  process.exit(0);
}
const [id, phase] = step;

console.log(`${text(plan, section(plan, /^## 0\. /, 'BUILD_PLAN.md'))}\n`);

// The phase introduction: from the phase heading to its first step.
const phaseSection = section(plan, new RegExp(`^### PHASE ${phase} `), 'BUILD_PLAN.md');
const firstStep = plan.findIndex((line, i) => i > phaseSection.start && line.startsWith('#### '));
console.log(`${text(plan, { start: phaseSection.start, end: firstStep })}\n`);

const stepSection = section(plan, new RegExp(`^#### Step ${id.replace('.', '\\.')} `), 'BUILD_PLAN.md');
console.log(`${text(plan, stepSection)}\n`);
console.log(`${text(plan, section(plan, /^## 5\. /, 'BUILD_PLAN.md'))}\n`);

const row = tests.find((line) => line.startsWith(`| ${id} |`));
console.log(`# Required tests (TEST_PLAN.md §10)\n\n${row ?? 'No row for this step.'}\n`);

// Line ranges, so that the agent reads those sections and not the whole file.
const wanted = new Set([...(row ?? '').matchAll(/§(\d+\.\d+)/g)].map((match) => match[1]));
if (/\bJ\d+/.test(row ?? '')) wanted.add('5.1');
for (const [marker, number] of [['SEC-A', '6.1'], ['SEC-W', '6.2'], ['SEC-C', '6.3'], ['SEC-K', '6.4']]) {
  if (row?.includes(marker)) wanted.add(number);
}
const pointer = (file, lines, number, level) => {
  const range = section(lines, new RegExp(`^${level} ${number.replace('.', '\\.')}\\.? `), file);
  return `- ${file}:${range.start + 1}-${range.end} ${lines[range.start].replace(/^#+ /, '')}`;
};
console.log('# Read next (only these lines)\n');
for (const number of wanted) console.log(pointer('TEST_PLAN.md', tests, number, '###'));
console.log(pointer('BUILD_PLAN.md', plan, '6', '##'));
if (Number(phase) >= 5) console.log(pointer('BUILD_PLAN.md', plan, '7', '##'));
