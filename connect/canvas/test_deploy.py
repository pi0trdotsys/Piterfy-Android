"""python3 -m unittest connect/canvas/test_deploy.py — wdrożenie na kopii drzewa serwera w katalogu tymczasowym, bez Dockera."""
import importlib.util, json, re, tempfile, unittest
from pathlib import Path

CONNECT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('deploy_canvas', CONNECT / 'deploy_canvas.py')
deploy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(deploy)
OLD = """// piterfy-lyrics-loader
  core.onload = () => { const ui = document.createElement('script'); ui.src = '/piterfy-ui/lyrics.js?v=' + version; document.head.appendChild(ui); };
// piterfy-canvas-loader
  core.onload = () => { const ui = document.createElement('script'); ui.src = '/piterfy-ui/canvas.js' + v; document.head.appendChild(ui); };
"""
CADDY = "{\n}\n\thandle_path /piterfy-ui/* {\n\t\tfile_server\n\t}\n"


class Deploy(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root, self.calls = Path(tmp.name), []
        self.stage, self.ui = self.root / 'discover/connectserver/canvas', self.root / 'discover/navidrome-ui'
        (self.stage / 'klipy').mkdir(parents=True)
        self.ui.mkdir(parents=True)
        for name in deploy.NAMES:
            (self.stage / name).write_text('new ' + name)
        (self.stage / 'canvas-clips.json').write_text(json.dumps({'clips': {'a': {'f': 'a.12345678'}}}))
        for ext in ('mp4', 'jpg'):
            (self.stage / f'klipy/a.12345678.{ext}').write_text(ext)
        (self.ui / 'canvas.js').write_text('old')
        (self.ui / 'piterfy.js').write_bytes(OLD.replace('\n', '\r\n').encode())
        (self.root / 'Caddyfile').write_text(CADDY)

    def test_installs_everything_and_can_run_again(self):
        backup = deploy.deploy(self.root, self.calls.append, 'a')
        main = (self.ui / 'piterfy.js').read_text()
        self.assertIn("['canvas-clips-core.js', 'canvas.js']", main)
        self.assertIn("['lyrics-source.js', 'lyrics.js']", main)
        self.assertEqual((self.ui / 'klipy/a.12345678.mp4').read_text(), 'mp4')
        self.assertEqual((backup / 'canvas.js').read_text(), 'old')
        self.assertEqual(self.calls, ['validate', 'reload'])
        caddy = (self.root / 'Caddyfile').read_text()
        deploy.deploy(self.root, self.calls.append, 'b')
        self.assertEqual((self.root / 'Caddyfile').read_text(), caddy)
        self.assertEqual((self.ui / 'piterfy.js').read_text(), main)

    def test_restores_on_invalid_caddy(self):
        def run(action):
            self.calls.append(action)
            if action == 'validate':
                raise RuntimeError('bad')
        before = (self.ui / 'piterfy.js').read_bytes()
        with self.assertRaises(RuntimeError):
            deploy.deploy(self.root, run, 'a')
        self.assertEqual((self.ui / 'canvas.js').read_text(), 'old')
        self.assertFalse((self.ui / 'lyrics-source.js').exists())
        self.assertEqual((self.ui / 'piterfy.js').read_bytes(), before)
        self.assertEqual((self.root / 'Caddyfile').read_text(), CADDY)
        self.assertEqual(self.calls, ['validate', 'reload'])

    def test_stops_before_changes_when_something_is_missing(self):
        (self.stage / 'klipy/a.12345678.jpg').unlink()
        with self.assertRaises(AssertionError):
            deploy.deploy(self.root, self.calls.append, 'a')
        self.assertEqual((self.ui / 'canvas.js').read_text(), 'old')
        self.assertEqual(self.calls, [])

    def test_repository_files_match_what_the_script_expects(self):
        main, caddy = deploy.read(CONNECT / 'web/piterfy.js'), deploy.read(CONNECT / 'stack/Caddyfile')
        self.assertEqual(deploy.patch_loaders(main), main)
        self.assertEqual(deploy.patch_caddy(caddy), caddy)
        rules = lambda text: re.search(r'handle_path /piterfy-ui/klipy/\* \{.*?\n\t\}', text, re.S).group(0)
        self.assertEqual(rules(caddy), rules(deploy.ROUTE))


if __name__ == '__main__':
    unittest.main()
