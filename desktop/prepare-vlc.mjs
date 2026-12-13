import { execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdir, readFile, writeFile } from 'node:fs/promises';
import { basename, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../build/desktop/', import.meta.url));
const cache = join(root, 'vlc-download');
const version = '3.0.24';
const nuget = `https://api.nuget.org/v3-flatcontainer/videolan.libvlc.windows/${version}/videolan.libvlc.windows.${version}.nupkg`;
const upstream = `https://download.videolan.org/pub/videolan/vlc/${version}/vlc-${version}.tar.xz`;

async function verifiedArchive(url, algorithm, encoding, expected) {
    const file = join(cache, basename(url));
    let bytes;
    try {
        bytes = await readFile(file);
    } catch (error) {
        if (error.code !== 'ENOENT') throw error;
    }
    const cached = Boolean(bytes);
    if (!cached) {
        const response = await fetch(url);
        if (!response.ok) throw new Error(`Could not download ${basename(url)} (HTTP ${response.status})`);
        bytes = Buffer.from(await response.arrayBuffer());
    }
    if (createHash(algorithm).update(bytes).digest(encoding) !== expected) {
        throw new Error(`Invalid ${algorithm} checksum for ${file}`);
    }
    if (!cached) await writeFile(file, bytes);
    return file;
}

await mkdir(cache, { recursive: true });
// NuGet catalog packageHash and VideoLAN's matching release archive .sha256.
const binaries = await verifiedArchive(nuget, 'sha512', 'base64',
    'Gt4Kk5nSNVVZ7z7dFnHDfwpLQMQIqWTJ6fshFnP/0A3erUdBkj7L5PLmWrVxkEVSh0WFk5CXiwEu8Me/c3Db7g==');
const source = await verifiedArchive(upstream, 'sha256', 'hex',
    'e7cab503d1d7d5849b89d2cf0e1ee60d0ef6d012407791b644b9cfc0cc225fdf');

for (const arch of ['x64', 'arm64']) {
    const runtime = join(root, 'vlc', arch);
    const sdk = join(cache, 'sdk', arch);
    const licenses = join(runtime, 'licenses');
    await mkdir(licenses, { recursive: true });
    await mkdir(sdk, { recursive: true });
    const files = ['libvlc.dll', 'libvlccore.dll', 'plugins', 'hrtfs', 'lua'];
    execFileSync('tar', ['-xf', binaries, '-C', runtime, '--strip-components=2', ...files.map(name => `build/${arch}/${name}`)]);
    execFileSync('tar', ['-xf', binaries, '-C', sdk, '--strip-components=2', `build/${arch}/include`, `build/${arch}/*.lib`]);
    const notices = ['COPYING', 'COPYING.LIB', 'AUTHORS', 'THANKS', 'README'];
    execFileSync('tar', ['-xf', source, '-C', licenses, '--strip-components=1', ...notices.map(name => `vlc-${version}/${name}`)]);
    await writeFile(join(licenses, 'NOTICE.txt'), `libVLC ${version} for Windows ${arch}
Copyright VideoLAN and the VLC authors. See AUTHORS and THANKS.

Onda Live loads the unmodified libVLC DLLs and plugins dynamically.
VideoLAN lists the NuGet package under LGPL-2.1-or-later (COPYING.LIB).
The VLC distribution also includes components licensed under the GPL (COPYING).
The VLC source and build instructions include the third-party dependency recipes in contrib/src.

Official package
https://www.nuget.org/packages/VideoLAN.LibVLC.Windows/${version}

VideoLAN source archive
${upstream}

Package build scripts
https://code.videolan.org/videolan/libvlc-nuget
`);
    console.log(`Verified and staged libVLC ${version} (${arch})`);
}
