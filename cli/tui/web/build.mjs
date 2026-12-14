import path from 'node:path';
import fs from 'node:fs/promises';
import {execFileSync} from 'node:child_process';

const root = process.cwd();
const cache = path.join(root, '.cache/web');
const go = (args, env = {}) => execFileSync('go', args, {
  encoding: 'utf8', env: {...process.env, ...env},
});
go(['mod', 'download']);
const workspace = go(['env', 'GOWORK']).trim() || 'off';
const library = go(['list', '-m', '-f', '{{.Dir}}', 'github.com/climit-cc/climit']).trim();
const {buildSite} = await import(path.join(library, 'web/build.mjs'));
const page = JSON.parse(go(['run', 'github.com/climit-cc/climit/cmd/site-config', 'climit.yaml']));
page.help = '<p>Edit YAML in INPUT. Choose a representation or debug stage for each output. Open its Options to select documents and plugins. Processing runs locally in a browser worker.</p>';
await fs.mkdir(cache, {recursive: true});
for (const file of ['package.json', 'package-lock.json']) {
  await fs.writeFile(path.join(cache, file + '.tmp'), await fs.readFile(path.join(library, 'web', file)));
  await fs.rename(path.join(cache, file + '.tmp'), path.join(cache, file));
}
execFileSync('npm', ['ci', '--ignore-scripts'], {cwd: cache});
execFileSync('npm', ['install', '--no-save', '--ignore-scripts', '@bjorn3/browser_wasi_shim@0.4.2'], {cwd: cache});
const {build} = await import(path.join(cache, 'node_modules/esbuild/lib/main.js'));
const support = path.join(cache, 'wasi.js');
await build({absWorkingDir: cache, entryPoints: ['@bjorn3/browser_wasi_shim'], bundle: true,
  format: 'iife', globalName: 'yamlstarWasi', outfile: support});
await buildSite({root, source: import.meta.dirname, cache, go, workspace,
  directories: workspace === 'off' ? [root] : [root, library],
  repositoryURL: page.repositoryURL, page, license: path.resolve('../../License'),
  processor: {wasm: path.resolve('../bin/yaml.wasm'), support, entry: path.join(import.meta.dirname, 'worker.js')}});
await fs.cp(path.join(cache, 'site'), path.resolve('../../www/docs/yaml'), {recursive: true});
