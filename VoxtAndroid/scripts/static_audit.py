"""Audit Android source syntax, internal imports, resource references, and UI actions."""

import re
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from pathlib import Path

import tree_sitter_java
import tree_sitter_kotlin
from tree_sitter import Language, Parser

ROOT = Path(__file__).resolve().parents[1]
PARSERS = {
    ".kt": Parser(Language(tree_sitter_kotlin.language())),
    ".java": Parser(Language(tree_sitter_java.language())),
}


def main() -> int:
    sources = {
        path: path.read_text()
        for path in (ROOT / "src").rglob("*")
        if path.suffix in PARSERS
    }
    failures = []
    declarations = defaultdict(list)
    symbols = {"dev.voxt.android.R", "dev.voxt.android.BuildConfig"}
    for path, source in sources.items():
        tree = PARSERS[path.suffix].parse(source.encode())
        if tree.root_node.has_error:
            failures.append(f"Syntax error: {path.relative_to(ROOT)}")
        package = re.search(r"^package\s+([\w.]+)", source, re.MULTILINE).group(1)
        for node in tree.root_node.children:
            if node.type in {
                "class_declaration",
                "interface_declaration",
                "object_declaration",
                "enum_declaration",
                "type_alias",
            }:
                match = re.search(
                    r"\b(?:enum(?:\s+class)?|class|interface|object|typealias)\s+(\w+)",
                    node.text.decode(),
                )
                if match:
                    qualified = f"{package}.{match.group(1)}"
                    declarations[qualified].append(path)
                    symbols.add(qualified)
        for name in re.findall(
            r"^(?:internal |private |public )?(?:const )?(?:fun|val)\s+(\w+)",
            source,
            re.MULTILINE,
        ):
            symbols.add(f"{package}.{name}")
    for qualified, paths in declarations.items():
        if len(paths) != 1:
            failures.append(f"Duplicate declaration: {qualified}: {paths}")
    for path, source in sources.items():
        for imported in re.findall(
            r"^import\s+(dev\.voxt\.android\.[\w.]+)", source, re.MULTILINE
        ):
            if not any(
                imported == symbol or imported.startswith(symbol + ".")
                for symbol in symbols
            ):
                failures.append(f"Unresolved internal import: {path.name}: {imported}")
    resources = set()
    for path in (ROOT / "src/main").rglob("*.xml"):
        document = ET.parse(path)
        if path.parent.name == "values":
            resources.update(
                (entry.tag, entry.attrib["name"])
                for entry in document.getroot()
                if "name" in entry.attrib
            )
    for path, source in sources.items():
        for kind, name in re.findall(r"(?<!android\.)R\.(string|color)\.(\w+)", source):
            if (kind, name) not in resources:
                failures.append(f"Missing resource: {path.name}: {kind}/{name}")
    package = ROOT / "src/main/java/dev/voxt/android"
    actions = (
        (package / "ui/VoxtUiState.kt")
        .read_text()
        .split("sealed interface VoxtAction {", 1)[1]
    )
    names = set(re.findall(r"\b(?:class|object)\s+(\w+)", actions))
    handlers = (package / "app/VoxtAppUiBinding.kt").read_text() + (
        package / "ui/VoxtMainActivity.kt"
    ).read_text()
    missing = names - set(re.findall(r"VoxtAction\.(\w+)", handlers))
    if missing:
        failures.append(f"Unhandled UI actions: {sorted(missing)}")
    manifest = ET.parse(ROOT / "src/main/AndroidManifest.xml")
    application = manifest.getroot().find("application")
    if (
        application.get("{http://schemas.android.com/apk/res/android}name")
        != ".VoxtApplication"
    ):
        failures.append("VoxtApplication is not registered")
    if failures:
        print("\n".join(failures))
        return 1
    print(
        f"PASS: {len(sources)} Kotlin/Java files parsed; {len(declarations)} top-level "
        f"types unique; internal imports, XML/resources and {len(names)} UI actions checked."
    )
    print(
        "Static audit only: Kotlin/Java type checking, Android lint and tests still require CI."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
