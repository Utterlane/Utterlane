"""Host-compiled compatibility and static boundary checks for the CrispASR facade."""
from __future__ import annotations

import os
import pathlib
import re
import shutil
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
CPP = ROOT / "app" / "src" / "main" / "cpp"
FAKE = ROOT / "tools" / "tests" / "crisp_engine_fake"
UPSTREAM_HEADERS = ("parakeet.h", "crispasr_session.h", "nemotron3_diar.h")
UPSTREAM_SYMBOL = re.compile(r"\b(?:parakeet_|crispasr_|nemotron3_diar_|utterlane_n3d_)[A-Za-z0-9_]*")


def read(path: pathlib.Path) -> str:
    return path.read_text(encoding="utf-8")


def includes(text: str) -> set[str]:
    return set(re.findall(r'^\s*#include\s*[<"]([^>"]+)[>"]', text, re.MULTILINE))


def find_compiler(environment_names, candidates):
    for name in environment_names:
        value = os.environ.get(name)
        if value and shutil.which(value):
            return shutil.which(value)
    for name in candidates:
        path = shutil.which(name)
        if path:
            return path
    return None


def function_body(text: str, name: str) -> str:
    match = re.search(rf"\b{re.escape(name)}\s*\(", text)
    if not match:
        raise AssertionError(f"Function not found: {name}")
    index = match.start()
    # Find the definition's opening brace after the parameter list.
    depth = 0
    cursor = match.end() - 1
    while cursor < len(text):
        character = text[cursor]
        if character == "(":
            depth += 1
        elif character == ")":
            depth -= 1
            if depth == 0:
                break
        cursor += 1
    open_brace = text.find("{", cursor)
    if open_brace < 0:
        raise AssertionError(f"Definition not found: {name}")
    depth = 0
    index = open_brace
    in_string = False
    in_char = False
    in_line_comment = False
    in_block_comment = False
    while index < len(text):
        character = text[index]
        following = text[index + 1] if index + 1 < len(text) else ""
        if in_line_comment:
            if character == "\n":
                in_line_comment = False
        elif in_block_comment:
            if character == "*" and following == "/":
                in_block_comment = False
                index += 1
        elif in_string:
            if character == "\\":
                index += 1
            elif character == '"':
                in_string = False
        elif in_char:
            if character == "\\":
                index += 1
            elif character == "'":
                in_char = False
        elif character == "/" and following == "/":
            in_line_comment = True
            index += 1
        elif character == "/" and following == "*":
            in_block_comment = True
            index += 1
        elif character == '"':
            in_string = True
        elif character == "'":
            in_char = True
        elif character == "{":
            depth += 1
        elif character == "}":
            depth -= 1
            if depth == 0:
                return text[open_brace + 1:index]
        index += 1
    raise AssertionError(f"Unbalanced body for {name}")


class CrispEngineStaticBoundaryTest(unittest.TestCase):
    def test_public_header_is_a_versioned_opaque_c_abi(self):
        header = read(CPP / "utterlane_engine.h")
        self.assertEqual(includes(header), {"stddef.h", "stdint.h"})
        self.assertNotIn("crispasr_open_params_v1", header)
        self.assertNotRegex(header, r"\b(?:struct\s+)?parakeet_context\b")
        self.assertIn("extern \"C\"", header)
        self.assertRegex(header, r"#define\s+UTTERLANE_ENGINE_API_VERSION_MAJOR\s+UINT32_C\(1\)")
        self.assertRegex(header, r"#define\s+UTTERLANE_ENGINE_API_VERSION_MINOR\s+UINT32_C\(2\)")
        self.assertIn("UTTERLANE_ENGINE_API_VERSION ((UTTERLANE_ENGINE_API_VERSION_MAJOR << 16) | UTTERLANE_ENGINE_API_VERSION_MINOR)", header)
        patterns = {
            "parakeet": r"#define\s+UTTERLANE_ENGINE_CAPABILITY_PARAKEET\s+\(UINT64_C\(1\)\s*<<\s*0\)",
            "session": r"#define\s+UTTERLANE_ENGINE_CAPABILITY_SESSION\s+\(UINT64_C\(1\)\s*<<\s*1\)",
            "diarization": r"#define\s+UTTERLANE_ENGINE_CAPABILITY_STREAMING_DIARIZATION\s+\(UINT64_C\(1\)\s*<<\s*2\)",
        }
        for label, pattern in patterns.items():
            self.assertRegex(header, pattern, label)
        required_line = next((line for line in header.splitlines() if line.startswith("#define UTTERLANE_ENGINE_REQUIRED_CAPABILITIES")), "")
        for capability in (
            "UTTERLANE_ENGINE_CAPABILITY_PARAKEET",
            "UTTERLANE_ENGINE_CAPABILITY_SESSION",
            "UTTERLANE_ENGINE_CAPABILITY_STREAMING_DIARIZATION",
        ):
            self.assertIn(capability, required_line)
        for symbol in (
            "utterlane_engine_api_version",
            "utterlane_engine_capabilities",
            "utterlane_engine_identity",
            "utterlane_engine_get_info",
            "utterlane_engine_check_compatibility",
            "utterlane_engine_last_error",
            "utterlane_parakeet_open",
            "utterlane_parakeet_transcribe",
            "utterlane_parakeet_transcribe_local",
            "utterlane_parakeet_stream_open",
            "utterlane_parakeet_stream_push",
            "utterlane_parakeet_stream_close",
            "utterlane_session_open",
            "utterlane_session_transcribe",
            "utterlane_speaker_stream_open",
            "utterlane_speaker_stream_push",
        ):
            self.assertRegex(header, rf"\b{symbol}\s*\(")

    def test_cmake_keeps_crispasr_includes_inside_the_engine_target(self):
        cmake = read(CPP / "CMakeLists.txt")
        self.assertRegex(cmake, r"add_library\s*\(\s*utterlane_engine\s+STATIC\s+utterlane_engine\.cpp\s*\)")
        self.assertRegex(cmake, r"add_library\s*\(\s*utterlane_crisp\s+SHARED\s+crisp_jni\.cpp\s+crisp_session_jni\.cpp\s*\)")
        self.assertIn("BUILD_SHARED_LIBS OFF", cmake)
        include_commands = re.findall(r"^\s*target_include_directories\s*\(\s*([^\s)]+)([^)]*)\)", cmake, re.MULTILINE)
        upstream_includes = [target for target, arguments in include_commands if "CRISP_SOURCE" in arguments]
        self.assertEqual(upstream_includes, ["utterlane_engine"])
        engine_includes = next(arguments for target, arguments in include_commands if target == "utterlane_engine")
        for fragment in ("${CRISP_SOURCE}/src", "${CRISP_SOURCE}/include", "${CRISP_SOURCE}/ggml/src"):
            self.assertIn(fragment, engine_includes)
        jni_includes = next(arguments for target, arguments in include_commands if target == "utterlane_crisp")
        self.assertNotIn("CRISP_SOURCE", jni_includes)
        self.assertIn("CMAKE_CURRENT_LIST_DIR", jni_includes)
        link_commands = {
            target: arguments for target, arguments in re.findall(
                r"^\s*target_link_libraries\s*\(\s*([^\s)]+)([^)]*)\)", cmake, re.MULTILINE)
        }
        self.assertIn("utterlane_engine", link_commands["utterlane_crisp"])
        self.assertIn("log", link_commands["utterlane_crisp"])
        self.assertNotIn("crispasr-lib", link_commands["utterlane_crisp"])
        self.assertRegex(link_commands["utterlane_engine"], r"\bPRIVATE\b.*\bcrispasr-lib\b")
        self.assertRegex(cmake, r"target_compile_options\s*\(\s*utterlane_crisp\s+PRIVATE\s+-O3\s+-fvisibility=hidden\s*\)")
        self.assertRegex(cmake, r"target_compile_options\s*\(\s*utterlane_engine\s+PRIVATE\s+-O3\s+-fvisibility=hidden\s*\)")
        self.assertIn('add_subdirectory("${CRISP_SOURCE}" "${CMAKE_BINARY_DIR}/crispasr" EXCLUDE_FROM_ALL)', cmake)
        self.assertIn("GGML_NATIVE OFF", cmake)
        self.assertIn("CRISPASR_CURL OFF", cmake)
        self.assertIn("CRISPASR_OPUS OFF", cmake)
        self.assertIn("GGML_CPU_ARM_ARCH \"armv8-a\"", cmake)

    def test_jni_sources_use_only_the_public_facade(self):
        jni_names = ("crisp_jni.cpp", "crisp_session_jni.cpp", "crisp_jni_common.h")
        for name in jni_names:
            text = read(CPP / name)
            used = includes(text)
            self.assertTrue(used.isdisjoint(UPSTREAM_HEADERS), f"Upstream header leaked into {name}: {used & set(UPSTREAM_HEADERS)}")
            self.assertNotIn("crispasr_open_params_v1", text)
            self.assertIsNone(UPSTREAM_SYMBOL.search(text), f"Upstream symbol leaked into {name}")
            self.assertNotRegex(text, r"\b(?:dlopen|LoadLibrary|FindLibrary)\b")
        for name in ("crisp_jni.cpp", "crisp_session_jni.cpp"):
            text = read(CPP / name)
            self.assertIn("utterlane_engine.h", includes(text))
            self.assertIn("crisp_jni_common.h", includes(text))
        source_files = [path for path in CPP.rglob("*") if path.suffix in (".c", ".cc", ".cpp", ".h", ".hpp")]
        for path in source_files:
            if path == CPP / "utterlane_engine.cpp":
                continue
            used = includes(read(path))
            self.assertTrue(used.isdisjoint(UPSTREAM_HEADERS), f"Upstream header leaked into {path.relative_to(ROOT)}")
            self.assertNotIn("crispasr_open_params_v1", read(path), f"Open-params layout leaked into {path.relative_to(ROOT)}")
        adapter = read(CPP / "utterlane_engine.cpp")
        self.assertTrue(set(UPSTREAM_HEADERS).issubset(includes(adapter)))
        self.assertIn("crispasr_open_params_v1", adapter)
        self.assertNotRegex(adapter, r"\b(?:dlopen|LoadLibrary|FindLibrary)\b")

    def test_jni_and_facade_enforce_the_version_capability_contract_before_opens(self):
        common = read(CPP / "crisp_jni_common.h")
        self.assertIn("utterlane_engine_check_compatibility", common)
        self.assertIn("UTTERLANE_ENGINE_API_VERSION", common)
        self.assertIn("UTTERLANE_ENGINE_REQUIRED_CAPABILITIES", common)
        jni_calls = {
            "crisp_jni.cpp": [("Java_io_github_lrq3000_utterlane_asr_CrispParakeetBackend_openNative", "utterlane_parakeet_open")],
            "crisp_session_jni.cpp": [
                ("Java_io_github_lrq3000_utterlane_asr_CrispGenericBackend_openNative", "utterlane_session_open"),
                ("Java_io_github_lrq3000_utterlane_asr_CrispSpeakerStream_openNative", "utterlane_speaker_stream_open"),
            ],
        }
        for name, entries in jni_calls.items():
            text = read(CPP / name)
            for function_name, engine_open in entries:
                body = function_body(text, function_name)
                self.assertIn("requireEngineCompatible(env)", body, f"{name}:{function_name} lacks compatibility check")
                self.assertIn(engine_open, body, f"{name}:{function_name} lacks facade open")
                self.assertLess(body.index("requireEngineCompatible(env)"), body.index(engine_open), function_name)
        adapter = read(CPP / "utterlane_engine.cpp")
        adapter_opens = {
            "utterlane_parakeet_open": "parakeet_init_from_file",
            "utterlane_session_open": "crispasr_session_open_with_params",
            "utterlane_speaker_stream_open": "nemotron3_diar_init_from_file",
        }
        for open_name, upstream_open in adapter_opens.items():
            body = function_body(adapter, open_name)
            self.assertIn("ensure_engine_compatible()", body, f"{open_name} lacks compatibility guard")
            self.assertIn(upstream_open, body, f"{open_name} lacks upstream call")
            self.assertLess(body.index("ensure_engine_compatible()"), body.index(upstream_open), open_name)


class CrispEngineFacadeHostTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.cc = find_compiler(("CC",), ("gcc", "clang", "cc"))
        cls.cxx = find_compiler(("CXX",), ("g++", "clang++", "c++"))
        cls.tools_available = cls.cc is not None and cls.cxx is not None

    def require_compilers(self):
        if not self.tools_available:
            self.skipTest("No host C/C++ compiler found for the facade compatibility test")

    def run_command(self, command):
        result = subprocess.run(command, cwd=ROOT, text=True, capture_output=True)
        if result.returncode != 0:
            self.fail(
                f"Command failed ({result.returncode}): {' '.join(map(str, command))}\n"
                f"stdout:\n{result.stdout}\nstderr:\n{result.stderr}"
            )
        return result

    def build_host_test(self):
        self.require_compilers()
        temporary = tempfile.TemporaryDirectory(prefix="utterlane-crisp-facade-")
        self.addCleanup(temporary.cleanup)
        output = pathlib.Path(temporary.name)
        extension = ".exe" if os.name == "nt" else ""
        engine_object = output / "utterlane_engine.o"
        fake_object = output / "fake_upstream.o"
        smoke_object = output / "header_smoke.o"
        compat_object = output / "compat.o"
        smoke_exe = output / f"header_smoke{extension}"
        compat_exe = output / f"compat{extension}"
        fixture = str(FAKE / "upstream")
        self.run_command([
            self.cxx, "-std=c++17", "-Wall", "-Wextra", "-Werror", "-I", str(CPP), "-I", fixture,
            "-c", str(CPP / "utterlane_engine.cpp"), "-o", str(engine_object),
        ])
        self.run_command([
            self.cxx, "-std=c++17", "-Wall", "-Wextra", "-Werror", "-I", str(CPP), "-I", fixture,
            "-c", str(FAKE / "fake_upstream.cpp"), "-o", str(fake_object),
        ])
        self.run_command([
            self.cc, "-std=c11", "-Wall", "-Wextra", "-Werror", "-I", str(CPP),
            "-c", str(FAKE / "public_header_smoke.c"), "-o", str(smoke_object),
        ])
        self.run_command([
            self.cxx, "-std=c++17", "-Wall", "-Wextra", "-Werror", "-I", str(CPP),
            "-c", str(FAKE / "utterlane_engine_compat_test.cpp"), "-o", str(compat_object),
        ])
        for binary, objects in ((smoke_exe, (smoke_object, engine_object, fake_object)),
                                (compat_exe, (compat_object, engine_object, fake_object))):
            self.run_command([self.cxx, *map(str, objects), "-o", str(binary)])
            self.run_command([str(binary)])
        return output

    def test_public_header_and_adapter_pass_host_compatibility_suite(self):
        self.build_host_test()

    def test_adapter_compiles_against_prepared_pinned_upstream_headers(self):
        self.require_compilers()
        source = ROOT / ".native-cache" / "crispasr"
        headers = [source / "src" / "parakeet.h", source / "include" / "crispasr_session.h", source / "src" / "nemotron3_diar.h"]
        if not all(path.is_file() for path in headers):
            self.skipTest("Pinned CrispASR sources are not prepared; run python tools/prepare_native.py")
        self.run_command([
            self.cxx, "-std=c++17", "-Wall", "-Wextra", "-Werror", "-fsyntax-only",
            "-I", str(CPP), "-I", str(source / "src"), "-I", str(source / "include"),
            "-I", str(source / "ggml" / "src"), str(CPP / "utterlane_engine.cpp"),
        ])


if __name__ == "__main__":
    unittest.main()
