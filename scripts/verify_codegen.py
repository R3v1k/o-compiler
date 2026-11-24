#!/usr/bin/env python3
"""Exercise the installed compiler and standalone generated JVM programs."""
from pathlib import Path
import os
import subprocess

ROOT = Path(__file__).resolve().parents[1]
CLI = ROOT / "build/install/o-compiler/bin/o-compiler"
OUT = ROOT / "build/codegen-smoke"
JAVA = str(Path(os.environ["JAVA_HOME"]) / "bin/java") if os.environ.get("JAVA_HOME") else "java"


def main():
    if not CLI.is_file():
        raise SystemExit("Run ./gradlew installDist first")
    OUT.mkdir(parents=True, exist_ok=True)
    checks = 0

    def run(name, command, expected=0, contains=None, last=None):
        nonlocal checks
        result = subprocess.run([str(x) for x in command], cwd=ROOT, text=True,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=45)
        (OUT / (name + ".log")).write_text(result.stdout)
        assert result.returncode == expected, (name, result.returncode, result.stdout)
        if contains is not None:
            assert contains in result.stdout, (name, result.stdout)
        if last is not None:
            assert result.stdout.strip().splitlines()[-1] == last, (name, result.stdout)
        checks += 1

    for name, expected, args in [("fibonacci", "55", ["--method-arg=10"]),
                                  ("collections", "60", []), ("inheritance", "42", [])]:
        for optimized in [False, True]:
            label = name + ("-optimized" if optimized else "-original")
            output = OUT / label
            run(label, [CLI, "--run", "--out=" + str(output), "--method=result", *args,
                        *(["--optimize"] if optimized else []), "examples/codegen/" + name + ".o"], last=expected)
            run(label + "-standalone", [JAVA, "-Xverify:all", "-cp", output,
                                        "o.runtime.Runner", "Main", "--method=result", *args], last=expected)
            assert (output / "o/generated/Main.class").read_bytes()[:4] == bytes.fromhex("cafebabe")
            assert ".method public" in (output / "o/generated/Main.j").read_text()
    run("semantic-error", [CLI, "--compile", "examples/semantic_type_error.o"], 1, "SEMANTIC ERROR")
    run("usage-error", [CLI, "--method=result", "examples/codegen/fibonacci.o"], 2, "require --run")
    run("unknown-entry", [CLI, "--run", "--entry=Missing", "examples/codegen/fibonacci.o"], 1,
        "unknown compiled entry class")
    run("bad-argument", [CLI, "--run", "--method=result", "--method-arg=Boolean:maybe",
                         "examples/codegen/fibonacci.o"], 1, "Runtime error")
    print(f"Code generation smoke checks passed: {checks}; transcripts: {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
