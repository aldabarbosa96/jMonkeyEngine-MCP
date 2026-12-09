// Compatibility entry point for clients registered before the Java launcher.
import { spawn } from 'node:child_process';
import { existsSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root = fileURLToPath(new URL('../', import.meta.url));
const downloads = path.join(root, 'jdks/downloads');
const local = existsSync(downloads) && readdirSync(downloads).find(name => name.startsWith('jdk-25'));
const home = local ? path.join(downloads, local) : process.env.JAVA_HOME;
const java = home ? path.join(home, 'bin/java') : 'java';
const child = spawn(java, ['-jar', path.join(root, 'build/launcher/jme-mcp.jar')], { stdio: 'inherit' });
child.on('error', error => { console.error(error.message); process.exitCode = 1; });
child.on('exit', code => { process.exitCode = code ?? 1; });
