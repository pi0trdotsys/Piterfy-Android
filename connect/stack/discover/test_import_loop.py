"""Start wątków tła w import_loop.py: każdy w swoim try, żeby błąd jednego nie wyłączał pozostałych (incydent: wątek audytu startował
tylko po błędzie analizy DJ, bo trafił do bloku except)."""
import ast
import unittest
from pathlib import Path

SOURCE = (Path(__file__).resolve().parent / "beets" / "import_loop.py").read_text(encoding="utf-8")


def imported(nodes):
    names = set()
    for node in ast.walk(ast.Module(body=nodes, type_ignores=[])):
        if isinstance(node, ast.Import):
            names.update(alias.name for alias in node.names)
    return names


class ImportLoopStartup(unittest.TestCase):
    def setUp(self):
        self.tries = [n for n in ast.parse(SOURCE).body if isinstance(n, ast.Try)]

    def test_every_worker_has_its_own_top_level_try(self):
        for module in ("peaks", "djfeatures", "audit_worker"):
            owners = [t for t in self.tries if module in imported(t.body)]
            self.assertEqual(len(owners), 1, f"{module}: oczekiwano jednego bloku try na najwyższym poziomie")
            calls = [n for n in ast.walk(ast.Module(body=owners[0].body, type_ignores=[]))
                     if isinstance(n, ast.Attribute) and n.attr == "start_background"]
            self.assertTrue(calls, f"{module}: brak start_background w tym samym bloku")

    def test_no_worker_is_started_from_an_except_block(self):
        for t in self.tries:
            for handler in t.handlers:
                self.assertFalse(imported(handler.body), "import w bloku except (wątek wystartuje tylko po błędzie)")


if __name__ == "__main__":
    unittest.main()
