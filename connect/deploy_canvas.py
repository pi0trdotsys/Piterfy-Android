"""Install the film Canvas in the existing Piterfy stack. Only static files, the piterfy.js loaders and one Caddy route change.

Stage first in <root>/discover/connectserver/canvas/: the files from NAMES (connect/web) and klipy/ (connect/canvas/out). Then run on the server.
On any error everything is restored. Old clips stay until the next run, so open pages keep working.
"""
from pathlib import Path
import datetime
import json
import shutil
import subprocess

NAMES = ('canvas-core.js', 'canvas-clips-core.js', 'canvas-clips.json', 'canvas.js', 'canvas.css', 'lyrics-core.js', 'lyrics-source.js', 'lyrics.js')
LOADERS = (('lyrics', "'/piterfy-ui/lyrics.js?v=' + version", "['lyrics-source.js', 'lyrics.js']", "'/piterfy-ui/' + name + '?v=' + version"),
           ('canvas', "'/piterfy-ui/canvas.js' + v", "['canvas-clips-core.js', 'canvas.js']", "'/piterfy-ui/' + name + v"))
ROUTE = """	# piterfy-canvas-clips
	handle_path /piterfy-ui/klipy/* {
		root * /srv/piterfy-ui/klipy
		@clip file
		header @clip Cache-Control "private, max-age=31536000, immutable"
		file_server
	}
"""


def patch_loaders(source):
    for name, old_src, files, new_src in LOADERS:
        if files in source:
            continue
        old = "  core.onload = () => { const ui = document.createElement('script'); ui.src = " + old_src + "; document.head.appendChild(ui); };"
        assert source.count(old) == 1, 'Unexpected ' + name + ' loader in piterfy.js; deployment stopped.'
        source = source.replace(old, "  core.onload = () => " + files + ".forEach((name) => { const ui = document.createElement('script'); ui.async = false; ui.src = " + new_src
                                + "; document.head.appendChild(ui); });")
    return source


def patch_caddy(source):
    if '/piterfy-ui/klipy/*' in source:
        return source
    marker = '\thandle_path /piterfy-ui/* {\n'
    assert source.count(marker) == 1, 'Unexpected Caddyfile; deployment stopped.'
    return source.replace(marker, ROUTE + marker)


def caddy(action):
    subprocess.run(['docker', 'exec', 'piterfy-caddy', 'caddy', action, '--config', '/etc/caddy/Caddyfile'], check=True)


def read(path):
    return path.read_bytes().decode('utf-8').replace('\r\n', '\n')


def deploy(root, run=caddy, stamp=None):
    stage, ui = root / 'discover/connectserver/canvas', root / 'discover/navidrome-ui'
    main, config = ui / 'piterfy.js', root / 'Caddyfile'
    assert all((stage / name).is_file() for name in NAMES), 'Stage all assets first.'
    stems = [clip['f'] for clip in json.loads(read(stage / 'canvas-clips.json'))['clips'].values()]
    clips = [stem + ext for stem in stems for ext in ('.mp4', '.jpg')]
    missing = [name for name in clips if not (stage / 'klipy' / name).is_file()]
    assert stems and not missing, 'Missing clips: ' + ', '.join(missing[:5])
    loaders, route = patch_loaders(read(main)), patch_caddy(read(config))
    backup = stage.parent / ('before-canvas-' + (stamp or datetime.datetime.now().strftime('%Y%m%d-%H%M%S')))
    backup.mkdir()
    targets = [*(ui / name for name in NAMES), main, config]
    existed = {path: path.exists() for path in targets}
    for path in targets:
        if existed[path]:
            shutil.copyfile(path, backup / path.name)
    try:
        (ui / 'klipy').mkdir(exist_ok=True)
        for name in clips:
            shutil.copyfile(stage / 'klipy' / name, ui / 'klipy' / name)
        for name in NAMES:
            shutil.copyfile(stage / name, ui / name)
        config.write_bytes(route.encode('utf-8'))  # Preserve the Docker bind-mounted inode.
        run('validate')
        run('reload')
        main.write_bytes(loaders.encode('utf-8'))  # Last: pages start asking for the new files only when they are all in place.
    except BaseException:
        for path in targets:
            if existed[path]:
                shutil.copyfile(backup / path.name, path)
            elif path.exists():
                path.unlink()
        try:
            run('reload')
        except Exception as error:  # noqa: BLE001 — the files are restored, report the original failure
            print('Caddy reload after restore failed:', error)
        raise
    return backup


if __name__ == '__main__':
    print('Canvas deployed; backup:', deploy(Path('/home/user/piterfy-stack')))
