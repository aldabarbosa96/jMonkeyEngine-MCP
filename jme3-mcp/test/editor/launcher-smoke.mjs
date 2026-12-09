import assert from 'node:assert/strict';
import { execFileSync, spawn } from 'node:child_process';
import { mkdtemp, mkdir, writeFile, readFile, access } from 'node:fs/promises';
import path from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../../', import.meta.url));
const profile = await mkdtemp(path.join(root, 'build/launcher-smoke-'));
const prefs = path.join(profile, 'config/Preferences/com/jme3/gde');
await mkdir(prefs, { recursive: true });
await mkdir(path.join(profile, 'projects'));
const project = path.join(profile, 'projects/Synthetic');
await mkdir(project);
await writeFile(path.join(project, 'assets.jmp'), 'assets.folder.name=assets\n');
await writeFile(path.join(prefs, 'core.properties'),
  'projects_path=' + profile.replaceAll('\\', '/') + '/projects\nuse_lwjgl_canvas=false\n');

const assets = path.join(project, 'assets');
await mkdir(path.join(assets, 'Materials'), { recursive: true });
await writeFile(path.join(assets, 'Materials/Probe.j3m'), 'Material Probe : Common/MatDefs/Misc/Unshaded.j3md {\n MaterialParameters {\n }\n}\n');
const java = path.join(process.env.JAVA_HOME, 'bin/java');

const scenes = path.join(assets, 'Scenes');
await mkdir(scenes);
execFileSync(java, ['--class-path', path.join(root, 'jme3-core-baselibs/release/modules/ext/*'),
  path.join(root, 'jme3-mcp/test/editor/SyntheticScenes.java'), scenes], {stdio:'inherit'});

async function open(asset, cold) {
  const child = spawn(java, ['-jar', path.join(root, 'build/launcher/jme-mcp.jar')], {
    env: { ...process.env, JME_SDK_USERDIR: profile, JME_MCP_TOKEN: '' }, stdio: ['pipe', 'pipe', 'inherit']
  });
  const lines = createInterface({ input: child.stdout })[Symbol.asyncIterator]();
  let id = 0;
  async function call(method, params) {
    child.stdin.write(JSON.stringify({ jsonrpc: '2.0', id: ++id, method, params }) + '\n');
    const reply = JSON.parse((await lines.next()).value);
    assert.equal(reply.id, id);
    assert.ok(!reply.error, JSON.stringify(reply.error));
    return reply.result;
  }
  try {
    await call('initialize', { protocolVersion: '2025-11-25', capabilities: {}, clientInfo: { name: 'smoke', version: '1' } });
    child.stdin.write('{"jsonrpc":"2.0","method":"notifications/initialized"}\n');
    const list = (await call('tools/list', {})).tools;
    const generated = JSON.parse(await readFile(path.join(root, 'build/mcp-catalog/tools.json'), 'utf8'));
    assert.deepEqual(list.map(t => t.name).sort(), generated.map(t => t.name).sort());
    if (cold) await assert.rejects(access(path.join(profile, 'lock')), {code:'ENOENT'});
    async function tool(name, args) {
      const result = await call('tools/call', {name, arguments:args});
      assert.ok(!result.isError, name + ': ' + JSON.stringify(result.content));
      return JSON.parse(result.content[0].text);
    }
    const scene = path.join(project, 'assets/Scenes', asset);
    const result = await call('tools/call', { name: 'open_scene', arguments: { path: scene } });
    assert.ok(!result.isError, result.content[0].text);
    assert.equal(result.structuredContent.path, scene);
    const pid = result.structuredContent.sdkPid;
    if (cold) sdkPid = pid;
    const node = await tool('create_node', {name:'Launcher probe'});
    await tool('transform_object', {id:node.id, translation:[1,2,3]});
    const dirty = await call('tools/call', {name:'open_scene', arguments:{path:path.join(assets,'Scenes/Alternate.j3o')}});
    assert.equal(dirty.isError, true);
    await tool('save_scene', {});
    await tool('open_material', {path:path.join(assets,'Materials/Probe.j3m')});
    await tool('set_material_scalar', {parameter:'PointSize', value:7});
    assert.match((await tool('get_material_source', {})).text, /PointSize\s*:\s*7/);
    await tool('save_material', {});
    const terrain = 'Scenes/LauncherTerrain.j3o';
    if (cold) {
      await tool('create_terrain', {project:assets.replaceAll('\\','/'), asset:terrain, mode:'flat', size:33, patchSize:17, alphaSize:32});
      await tool('close_terrain', {onModified:'save'});
    }
    await tool('open_terrain', {path:path.join(assets,terrain)});
    assert.equal((await tool('sample_terrain_heights', {points:[[8,8]]})).samples[0].height, 0);
    await tool('close_terrain', {});
    return pid;
  } finally { child.stdin.end(); }
}

console.log('Isolated SDK profile:', profile);
let sdkPid;
try {
  sdkPid = await open('First.j3o', true);
  console.log('Cold start confirmed in SDK PID', sdkPid);
  const jar = path.join(root, 'build/launcher/jme-mcp.jar');
  execFileSync(path.join(process.env.JAVA_HOME,'bin/javac'), ['-cp',jar,'-d',profile,
    path.join(root,'jme3-mcp/test/editor/BridgeSessionProbe.java')], {stdio:'inherit'});
  execFileSync(java, ['-cp',[jar,profile].join(path.delimiter),'com.jme3.launcher.BridgeSessionProbe',String(sdkPid)],
    {stdio:'inherit',env:{...process.env,JME_SDK_USERDIR:profile,JME_MCP_TOKEN:''}});
  console.log('Each client has its own credential; disconnecting revokes just that credential.');
  assert.equal(await open('Second.j3o', false), sdkPid);
  console.log('Second client opened a different scene in the same SDK.');
} finally {
  // This fresh, unique profile belongs exclusively to this smoke test.
  if (sdkPid) process.kill(sdkPid);
}
