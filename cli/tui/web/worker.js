importScripts('./worker-support.js' + self.location.search);

let module;
self.onmessage = async ({data}) => {
  try {
    if (data.module) {
      module = data.module;
      self.postMessage({ready: true});
      return;
    }
    const {WASI, File, OpenFile} = self.yamlstarWasi;
    const input = new File(new TextEncoder().encode(data.input));
    const stdout = new File([]);
    const stderr = new File([]);
    const args = ['yaml', '--no-install', ...JSON.parse(data.args), '-'];
    const env = ['HOME=/home/yaml', 'PATH=/usr/bin', 'USER=yaml', 'TMPDIR=/tmp', 'EDITOR=vim'];
    const wasi = new WASI(args, env, [input, stdout, stderr].map(f => new OpenFile(f)));
    const instance = await WebAssembly.instantiate(module, {wasi_snapshot_preview1: wasi.wasiImport});
    const status = wasi.start(instance);
    const decode = file => new TextDecoder().decode(file.data);
    self.postMessage({text: decode(stdout), error: decode(stderr) || (status ? 'yaml exited with ' + status : '')});
  } catch (error) {
    self.postMessage({text: '', error: String(error)});
  }
};
