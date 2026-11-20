import test from 'node:test';
import { execFileSync } from 'node:child_process';
import { resolve } from 'node:path';

test('public stylesheet matches its source modules', () => {
    execFileSync(process.execPath, ['scripts/build-css.mjs', '--check'], {
        cwd: resolve(import.meta.dirname, '../../..'),
        stdio: 'pipe'
    });
});
