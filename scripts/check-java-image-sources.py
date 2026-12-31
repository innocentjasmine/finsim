#!/usr/bin/env python3
"""Verify the Java images are built from the checkout, not from a JAR left in build/libs.

Each image is built twice. The clean build must hold the classes and resources of the checkout. The
second one runs beside a JAR of another revision, which differs only in the bytes of one class, and
must match the clean build byte for byte.
"""

import io
import re
import subprocess
import tarfile
import tempfile
import zipfile
from contextlib import contextmanager
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODULES = ("finsim-api", "samples/bank-java", "samples/atm-java")
MIGRATIONS = ("finsim-api", "finsim-registry")
CLASSES = "BOOT-INF/classes/"
OWN_LIBRARY = re.compile(r"BOOT-INF/lib/finsim-.*\.jar$")


class ImageMismatch(Exception):
    """The image does not hold what it must."""


def app_jar(image):
    container = subprocess.run(
        ["docker", "create", image], check=True, stdout=subprocess.PIPE, text=True
    ).stdout.strip()
    try:
        archive = subprocess.run(
            ["docker", "cp", f"{container}:/app/app.jar", "-"], check=True, stdout=subprocess.PIPE
        ).stdout
    finally:
        subprocess.run(["docker", "rm", container], check=True, stdout=subprocess.DEVNULL)
    with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
        return tar.extractfile("app.jar").read()


def migrations_in(jar):
    """The migrations by file name, from the application and from the libraries inside it."""
    found = {}
    for name in jar.namelist():
        if "db/migration/" in name and name.endswith(".sql"):
            found[Path(name).name] = jar.read(name)
        elif OWN_LIBRARY.match(name):
            with zipfile.ZipFile(io.BytesIO(jar.read(name))) as library:
                found.update(migrations_in(library))
    return found


def contents_of(jar):
    """The application's own top-level classes, by name, and its resources, by content."""
    names = [name.removeprefix(CLASSES) for name in jar.namelist() if name.startswith(CLASSES)]
    classes = {
        name.removesuffix(".class") for name in names if name.endswith(".class") and "$" not in name
    }
    resources = {
        name: jar.read(CLASSES + name)
        for name in names
        if name and not name.endswith(("/", ".class")) and not name.startswith("META-INF/")
    }
    return classes, resources


def contents_in_checkout(module):
    java = ROOT / module / "src/main/java"
    resources = ROOT / module / "src/main/resources"
    return (
        {path.relative_to(java).with_suffix("").as_posix() for path in java.rglob("*.java")},
        {
            path.relative_to(resources).as_posix(): path.read_bytes()
            for path in resources.rglob("*")
            if path.is_file()
        },
    )


def build(module, image):
    subprocess.run(
        ["docker", "build", "-f", str(ROOT / module / "Dockerfile"), "-t", image, str(ROOT)],
        check=True,
    )


def built_files(data):
    """Every file built here, nested classes included, by its path and content; not the archive's timestamps."""
    found = {}
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        for name in jar.namelist():
            if name.startswith(CLASSES) and not name.endswith("/"):
                found[name] = jar.read(name)
            elif OWN_LIBRARY.match(name):
                with zipfile.ZipFile(io.BytesIO(jar.read(name))) as library:
                    found.update(
                        {
                            f"{name}!{entry}": library.read(entry)
                            for entry in library.namelist()
                            if not entry.endswith("/")
                        }
                    )
    return found


def of_another_revision(data):
    """The same JAR with other bytecode in one class; every name and resource stays."""
    changed = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as jar, zipfile.ZipFile(changed, "w") as other:
        target = next(
            (
                name
                for name in jar.namelist()
                if name.startswith(CLASSES) and name.endswith(".class")
            ),
            None,
        )
        if target is None:
            raise ImageMismatch("the image has no classes of its own")
        for entry in jar.infolist():
            other.writestr(entry, jar.read(entry) + (b"\0" if entry.filename == target else b""))
    return changed.getvalue()


@contextmanager
def jar_left_in_build_libs(module, data):
    """Put a JAR where an earlier build would have left it, and take away only what was put there."""
    libs = ROOT / module / "build/libs"
    made = [folder for folder in (libs, libs.parent) if not folder.exists()]
    libs.mkdir(parents=True, exist_ok=True)
    try:
        # A new name each time, which sorts first, as a JAR of an earlier version would.
        with tempfile.NamedTemporaryFile(dir=libs, prefix="0-stale-", suffix=".jar") as stale:
            stale.write(data)
            stale.flush()
            yield
    finally:
        for folder in made:
            folder.rmdir()


def require_equal(what, actual, expected):
    if not expected:
        raise ImageMismatch(f"{what}: nothing to compare with")
    if actual != expected:
        differing = sorted(
            name
            for name in actual.keys() | expected.keys()
            if actual.get(name) != expected.get(name)
        )
        raise ImageMismatch(f"{what}: {len(differing)} differ, such as {differing[:10]}")


def require_checkout(module, data):
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        classes, resources = contents_of(jar)
        expected_classes, expected_resources = contents_in_checkout(module)
        require_equal(
            f"{module}: classes",
            dict.fromkeys(classes, True),
            dict.fromkeys(expected_classes, True),
        )
        require_equal(f"{module}: resources", resources, expected_resources)
        if module == "finsim-api":
            checkout = {
                path.name: path.read_bytes()
                for owner in MIGRATIONS
                for path in (ROOT / owner / "src/main/resources/db/migration").glob("*.sql")
            }
            require_equal(f"{module}: migrations", migrations_in(jar), checkout)


def require_same_build(module, data, clean):
    require_equal(
        f"{module}: files built beside a stale JAR", built_files(data), built_files(clean)
    )


def check(module):
    image = f"{module.split('/')[-1]}:source-check"
    build(module, image)
    clean = app_jar(image)
    require_checkout(module, clean)
    print(f"{module}, built clean: the image matches the checkout")

    stale = of_another_revision(clean)
    require_checkout(module, stale)  # its names and resources give nothing away
    try:
        require_same_build(module, stale, clean)
    except ImageMismatch as rejected:
        print(f"{module}, a JAR of another revision is rejected: {rejected}")
    else:
        raise ImageMismatch(f"{module}: a JAR of another revision passes for the clean build")

    with jar_left_in_build_libs(module, stale):
        build(module, image)
    require_same_build(module, app_jar(image), clean)
    print(f"{module}, built beside a stale JAR: the image matches the clean build")


def main():
    for module in MODULES:
        check(module)


if __name__ == "__main__":
    main()
