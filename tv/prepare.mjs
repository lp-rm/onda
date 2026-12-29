import { copyFile, mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const tv = dirname(fileURLToPath(import.meta.url));
const workspace = resolve(tv, "..");
const stage = join(workspace, "build", "tv");
const sharedFiles = ["index.html", "styles.css", "data.js", "playback.js", "app.js"];

for (const platform of ["webos", "webos-hd", "tizen"]) {
    const destination = join(stage, platform);
    await mkdir(destination, { recursive: true });
    await Promise.all(sharedFiles.map(file => copyFile(join(tv, "src", file), join(destination, file))));
    await copyFile(
        join(workspace, "app", "src", "main", "res", "drawable-nodpi", "onda_hero.jpg"),
        join(destination, "onda-hero.jpg"),
    );

    const indexPath = join(destination, "index.html");
    const page = await readFile(indexPath, "utf8");
    const closingHead = /<\/head>/i;
    if (!closingHead.test(page)) throw new Error("The TV page does not contain a head tag.");

    if (platform === "tizen") {
        await copyFile(join(tv, "tizen", "config.xml"), join(destination, "config.xml"));
        await copyFile(join(tv, "assets", "tizen-icon.png"), join(destination, "icon.png"));
        // Tizen 4 ships Chromium 56. Compile shared modules only for Samsung.
        const { transform } = await import("esbuild");
        const desktop = join(workspace, "desktop");
        const scripts = ["watch", "feed", "catalog", "library", "football-channels", "football-data", "football"];
        for (const name of scripts) {
            const src = await readFile(join(desktop, name + ".js"), "utf8");
            const result = await transform(src, { target: "chrome56", charset: "utf8" });
            await writeFile(join(destination, name + ".js"), result.code);
        }
        await copyFile(join(desktop, "catalog.css"), join(destination, "catalog.css"));
        await copyFile(join(desktop, "football.css"), join(destination, "football.css"));
        await copyFile(join(tv, "src", "quality.js"), join(destination, "quality.js"));
        for (const file of ["network.js", "platform.js", "remote.js", "player.js", "samsung.css"]) {
            await copyFile(join(tv, "tizen", file), join(destination, file));
        }
        const tizenPage = page.replace('    <script src="app.js"></script>',
            [...scripts, "quality", "remote", "player", "app"].map(name => '    <script src="' + name + '.js"></script>').join("\n"));
        await writeFile(indexPath, tizenPage.replace(
            closingHead, () => '    <script src="$WEBAPIS/webapis/webapis.js"></script>\n    <script src="network.js"></script>\n    <script src="platform.js"></script>\n    <link rel="stylesheet" href="catalog.css">\n    <link rel="stylesheet" href="samsung.css">\n    <link rel="stylesheet" href="football.css">\n</head>',
        ));
    } else {
        const info = JSON.parse(await readFile(join(tv, "webos", "appinfo.json"), "utf8"));
        if (platform === "webos-hd") info.resolution = "1280x720";
        await writeFile(join(destination, "appinfo.json"), JSON.stringify(info, null, 2) + "\n");
        await copyFile(join(tv, "assets", "webos-icon.png"), join(destination, "icon.png"));
        await copyFile(join(tv, "assets", "webos-large-icon.png"), join(destination, "large-icon.png"));
        await copyFile(join(tv, "webos", "webOSTV.js"), join(destination, "webOSTV.js"));
        await copyFile(join(tv, "webos", "network.js"), join(destination, "network.js"));
        await writeFile(indexPath, page.replace(
            closingHead, '    <script src="webOSTV.js"></script>\n    <script src="network.js"></script>\n</head>',
        ));
    }
    console.log(destination);
}
