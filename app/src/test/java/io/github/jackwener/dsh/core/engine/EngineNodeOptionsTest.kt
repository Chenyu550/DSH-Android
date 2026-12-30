package io.github.jackwener.dsh.core.engine

import org.junit.Assert.assertEquals
import org.junit.Test

/** #66: the user-supplied Node option channel. */
class EngineNodeOptionsTest {
    @Test fun `a user option is merged after the app's own`() {
        val merged = EngineRuntimeEnv.mergeNodeOptions(
            "--max-old-space-size=768",
            EngineRuntimeEnv.RUNTIME_NODE_OPTIONS + EngineRuntimeEnv.parseExtraNodeOptions("  --no-maglev  "),
        )
        assertEquals("--max-old-space-size=768 --network-family-autoselection-attempt-timeout=1500 --no-maglev", merged)
    }

    @Test fun `no input adds nothing and keeps the app's own options`() {
        assertEquals(emptyList<String>(), EngineRuntimeEnv.parseExtraNodeOptions(null))
        assertEquals(emptyList<String>(), EngineRuntimeEnv.parseExtraNodeOptions("   \n\t "))
        assertEquals(
            "--max-old-space-size=768 --network-family-autoselection-attempt-timeout=1500",
            EngineRuntimeEnv.mergeNodeOptions("--max-old-space-size=768", EngineRuntimeEnv.RUNTIME_NODE_OPTIONS + EngineRuntimeEnv.parseExtraNodeOptions("")),
        )
    }

    @Test fun `code-loading flags and stray values are refused`() {
        assertEquals(
            listOf("--no-opt", "--stack-trace-limit=64"),
            EngineRuntimeEnv.parseExtraNodeOptions(
                "--require=/tmp/x.cjs -r /tmp/y.cjs --eval=1 -e 1 --print=1 -p 1 --import=data:1 --expose-internals --no-opt --stack-trace-limit=64",
            ),
        )
    }

    @Test fun `a user value for an app flag replaces it, duplicates collapse`() {
        assertEquals(
            "--max-old-space-size=1536",
            EngineRuntimeEnv.mergeNodeOptions("--max-old-space-size=768", EngineRuntimeEnv.parseExtraNodeOptions("--max-old-space-size=1536")),
        )
        assertEquals(listOf("--no-opt"), EngineRuntimeEnv.parseExtraNodeOptions("--no-opt --no-opt"))
    }

    @Test fun `malformed, debugger and exit-at-once flags are named for the settings field`() {
        assertEquals(listOf("--inspect=0.0.0.0:9229", "--version", "no-opt", "--x y"),
            EngineRuntimeEnv.rejectedNodeOptions("--no-opt --inspect=0.0.0.0:9229 --version no-opt --x\u00a0y").map { it.replace('\u00a0', ' ') })
        assertEquals(emptyList<String>(), EngineRuntimeEnv.rejectedNodeOptions("--max-old-space-size=1024 --stack-trace-limit=64"))
    }

    @Test fun `compatibility mode puts its flags before the user's options`() {
        val s = io.github.jackwener.dsh.core.data.Settings()
        val compat = "--no-sparkplug --no-maglev --no-turbofan --regexp-interpret-all --liftoff-only"
        assertEquals("", s.engineExtraNodeOptions)
        assertEquals(compat, s.copy(engineCompatAutoAt = 1).engineExtraNodeOptions)
        assertEquals("--stack-trace-limit=64", s.copy(engineCompatAutoAt = 1, engineCompat = false, engineNodeOptions = "--stack-trace-limit=64").engineExtraNodeOptions)
        assertEquals("$compat --stack-trace-limit=64", s.copy(engineCompat = true, engineNodeOptions = "--stack-trace-limit=64").engineExtraNodeOptions)
    }

    @Test fun `compatibility mode keeps WebAssembly, which networking and images need`() {
        // --jitless removes WebAssembly: undici's HTTP/1 parser (every model request) and sharp fail.
        assertEquals(false, "--jitless" in EngineRuntimeEnv.COMPAT_OPTIONS)
        assertEquals(listOf("--jitless", "--no-expose-wasm"), EngineRuntimeEnv.rejectedNodeOptions("--jitless --no-expose-wasm --no-maglev"))
        // Underscore, single-dash V8 aliases, and Node 24 config/snapshot/test-setup flags are also refused.
        assertEquals(
            listOf("--experimental_loader=/tmp/x.mjs", "-jitless", "--no_expose_wasm", "--experimental-config-file=/tmp/c.json", "--build-snapshot", "--test-global-setup=/tmp/s.js"),
            EngineRuntimeEnv.rejectedNodeOptions("--experimental_loader=/tmp/x.mjs -jitless --no_expose_wasm --experimental-config-file=/tmp/c.json --build-snapshot --test-global-setup=/tmp/s.js --no-maglev"),
        )
    }

    @Test fun `crash times from every import are kept sorted, once, and bounded`() {
        assertEquals(listOf(1L, 2L, 3L), EngineDiagnostics.mergeCrashTimes(listOf(3L, 1L), listOf(2L, 3L)))
        assertEquals((5L..20L).toList(), EngineDiagnostics.mergeCrashTimes((1L..10L).toList(), (11L..20L).toList()))
    }

    @Test fun `native crash signals, not kills, count toward compatibility mode`() {
        val signaled = android.app.ApplicationExitInfo.REASON_SIGNALED
        assertEquals(listOf(true, true, true, false, false), listOf(11, 7, 4, 9, 15).map { EngineDiagnostics.isNativeCrash(signaled, it) })
        assertEquals(true, EngineDiagnostics.isNativeCrash(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, 0))
    }
}
