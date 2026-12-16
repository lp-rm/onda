import { execFileSync } from 'node:child_process';
import { existsSync, readdirSync } from 'node:fs';
import { join } from 'node:path';

function latest(folder) {
    return readdirSync(folder).filter(name => /^\d+(\.\d+)+$/.test(name))
        .sort(new Intl.Collator('en', { numeric: true }).compare).at(-1);
}

export function buildNative(output, arch) {
    const x86 = process.env['ProgramFiles(x86)'];
    const vswhere = join(x86, 'Microsoft Visual Studio', 'Installer', 'vswhere.exe');
    const vs = execFileSync(vswhere, ['-latest', '-products', '*', '-property', 'installationPath'],
        { encoding: 'utf8', windowsHide: true }).trim();
    const tools = join(vs, 'VC', 'Tools', 'MSVC');
    const vc = join(tools, latest(tools));
    const kit = process.env.WindowsSdkDir || join(x86, 'Windows Kits', '10');
    const sdk = latest(join(kit, 'Lib'));
    const compiler = join(vc, 'bin', 'Host' + process.arch, arch, 'cl.exe');
    if (!existsSync(compiler)) throw new Error('Install Visual Studio C++ build tools for ' + arch);
    const vlc = join(output, 'vlc-download', 'sdk', arch);
    const runtime = join(output, 'vlc', arch);
    const compile = (name, exe, flags) => execFileSync(compiler, [
        '/nologo', '/std:c++17', '/EHsc', '/O2', '/MT', '/W4', '/utf-8',
        '/I' + join(vc, 'include'), '/I' + join(vlc, 'include'),
        ...['ucrt', 'shared', 'um'].map(dir => '/I' + join(kit, 'Include', sdk, dir)),
        '/Fo' + join(output, name + '-' + arch + '.obj'), '/Fe' + exe, ...flags,
        join(import.meta.dirname, 'native', name + '.cpp'),
        '/link', '/IMPLIB:' + join(output, name + '-' + arch + '.lib'), '/LIBPATH:' + join(vc, 'lib', arch),
        ...['ucrt', 'um'].map(dir => '/LIBPATH:' + join(kit, 'Lib', sdk, dir, arch)),
    ], { windowsHide: true, stdio: 'inherit' });
    compile('timing', join(runtime, 'plugins', 'libondatiming_plugin.dll'),
        ['/LD', '/external:I' + join(vlc, 'include', 'vlc', 'plugins'), '/external:W0', join(vlc, 'libvlccore.lib')]);
    compile('player', join(runtime, 'onda-player.exe'), [join(vlc, 'libvlc.lib')]);
}
