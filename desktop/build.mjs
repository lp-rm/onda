import { execFile } from 'node:child_process';
import { copyFile, cp, mkdir, readFile, writeFile } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { buildNative } from './build-native.mjs';
import { basename, dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';

const desktop = dirname(fileURLToPath(import.meta.url));
const root = resolve(desktop, '..');
const output = join(root, 'build', 'desktop');
const application = join(output, 'app');
const renderer = join(application, 'renderer');
const shared = join(root, 'tv', 'src');
const modules = join(desktop, 'node_modules');
const { name, productName, version, devDependencies } = JSON.parse(await readFile(join(desktop, 'package.json')));
const packaging = process.argv.includes('--package');
if (packaging || !process.argv.includes('--ui-only')) {
    if (packaging || !existsSync(join(output, 'vlc', process.arch, 'libvlc.dll'))) await import('./prepare-vlc.mjs');
    for (const arch of packaging ? ['arm64', 'x64'] : [process.arch]) buildNative(output, arch);
}

await mkdir(join(renderer, 'licenses'), { recursive: true });
await Promise.all([
    ...['main.cjs', 'preload.cjs', 'host-network.cjs', 'feed.js', 'vlc-host.cjs'].map(file => copyFile(join(desktop, file), join(application, file))),
    copyFile(join(desktop, 'vlc.js'), join(renderer, 'vlc.js')),
    ...['library.js', 'feed.js', 'watch.js', 'catalog.js', 'catalog.css', 'player.css',
        'football-channels.js', 'football-data.js', 'football.js', 'football.css'].map(file => copyFile(join(desktop, file), join(renderer, file))),
    ...['styles.css', 'data.js', 'quality.js', 'playback.js', 'app.js'].map(file => copyFile(join(shared, file), join(renderer, file))),
    copyFile(join(desktop, 'ui.css'), join(renderer, 'desktop.css')),
    copyFile(join(desktop, 'ui.js'), join(renderer, 'desktop.js')),
    copyFile(join(desktop, 'streaming.js'), join(renderer, 'desktop-streaming.js')),
    copyFile(join(root, 'tv', 'assets', 'tizen-icon.png'), join(renderer, 'icon.png')),
    copyFile(join(root, 'app', 'src', 'main', 'res', 'drawable-nodpi', 'onda_hero.jpg'), join(renderer, 'onda-hero.jpg')),
    copyFile(join(modules, 'hls.js', 'dist', 'hls.min.js'), join(renderer, 'hls.js')),
    copyFile(join(modules, 'hls.js', 'LICENSE'), join(renderer, 'licenses', 'hls.txt')),
    copyFile(join(modules, 'mpegts.js', 'dist', 'mpegts.js'), join(renderer, 'mpegts.js')),
    copyFile(join(modules, 'mpegts.js', 'LICENSE'), join(renderer, 'licenses', 'mpegts.txt')),
    copyFile(join(modules, 'mpegts.js', 'dist', 'mpegts.js.LICENSE.txt'), join(renderer, 'licenses', 'mpegts-bundle.txt')),
    writeFile(join(application, 'package.json'), JSON.stringify({ name, productName, version, main: 'main.cjs' }, null, 2) + '\n'),
]);

const index = await readFile(join(shared, 'index.html'), 'utf8');
const scripts = ['hls.js', 'mpegts.js', 'vlc.js', 'desktop-streaming.js', 'playback.js', 'watch.js', 'desktop.js', 'feed.js',
    'catalog.js', 'library.js', 'quality.js', 'football-channels.js', 'football-data.js', 'football.js', 'app.js'];
const sharedScripts = /    <script src="playback\.js"><\/script>\s*<script src="app\.js"><\/script>/;
if (!sharedScripts.test(index) || !index.includes('</head>')) throw new Error('The shared TV page is missing its desktop insertion points.');
await writeFile(join(renderer, 'index.html'), index
    .replace('</head>', ['desktop.css', 'catalog.css', 'player.css', 'football.css'].map(file => `    <link rel="stylesheet" href="${file}">`).join('\n') + '\n</head>')
    .replace(sharedScripts, scripts.map(script => `    <script src="${script}"></script>`).join('\n')));

if (packaging) {
    const { packager } = await import('@electron/packager');
    const exec = promisify(execFile);
    const icon = join(output, 'onda.ico');
    const png = await readFile(join(renderer, 'icon.png'));
    const header = Buffer.alloc(22);
    header.writeUInt16LE(1, 2);
    header.writeUInt16LE(1, 4);
    header[6] = png.readUInt32BE(16);
    header[7] = png.readUInt32BE(20);
    header.writeUInt16LE(1, 10);
    header.writeUInt16LE(32, 12);
    header.writeUInt32LE(png.length, 14);
    header.writeUInt32LE(header.length, 18);
    await writeFile(icon, Buffer.concat([header, png]));
    const checksums = JSON.parse(await readFile(join(modules, 'electron', 'checksums.json')));

    const distributions = await packager({
        dir: application,
        out: join(output, 'packages'),
        name: productName,
        electronVersion: devDependencies.electron,
        download: { cacheRoot: join(output, 'electron-cache'), checksums },
        platform: 'win32',
        arch: ['arm64', 'x64'],
        asar: true,
        overwrite: true,
        tmpdir: false,
        icon,
        win32metadata: { FileDescription: productName, ProductName: productName },
    });
    await Promise.all(distributions.map(async (folder) => {
        const arch = basename(folder).split('-').at(-1);
        await cp(join(output, 'vlc', arch), join(folder, 'resources', 'vlc'), { recursive: true });
        const zip = join(output, `Onda-Live-Windows-${arch}.zip`);
        await exec('tar.exe', ['-caf', zip, '-C', dirname(folder), basename(folder)]);
        console.log(zip);
    }));
}
