# Compose Windows Native port

The upstream snapshots below are normal tracked files. Keep upstream imports separate from port changes so subsequent updates can be reviewed against the pinned revisions.

| Directory | Upstream revision | Imported scope |
| --- | --- | --- |
| [compose-multiplatform](compose-multiplatform/) | [v1.12.2](https://github.com/JetBrains/compose-multiplatform/tree/ab304f2538657d9f7077bdb40797f5db618b4c84) | Full source archive including plugin, resources, and examples |
| [compose-multiplatform-core](compose-multiplatform-core/) | [v1.12.2](https://github.com/JetBrains/compose-multiplatform-core/tree/5f017375d926c73f1937408601b6cb28c12a8812) | `compose/`, Lifecycle ViewModel Compose, NavigationEvent and its Compose integration, plus upstream license, version catalogs and multiplatform notes |
| [compose-material3](compose-material3/) | [v1.13.0-rc01](https://github.com/JetBrains/compose-multiplatform-core/tree/f39822e6a77eea5d194e4f9bb56cb6961321b849) | Material3, ripple modules and graphics shapes |
| [skiko](skiko/) | [v0.150.2](https://github.com/JetBrains/skiko/tree/caed3841b8725429bb9b9805ff162a40eb7bce47) | Full source archive, matching the Compose Core version catalog |

Core is a partial source snapshot. Its AndroidX root build and related modules can be imported as needed for the port. The app currently resolves the upstream published libraries through Gradle.

## Windows x64 Runtime check

```pwsh
.\gradlew.bat :windowsComposeRuntime:linkDebugExecutableMingwX64
.\experiments\windows-compose-runtime\build\bin\mingwX64\debugExecutable\KherryComposeRuntime.exe --smoke
```

Omit `--smoke` to interact with the window. The experiment uses the published Compose Runtime 1.12.2 mingwX64 library, a Win32 message loop and a native button. The smoke check clicks the button, waits for recomposition and verifies the new button label through Win32.

## Skia ABI check

Skiko 0.150.2 pins Skia `m150-a3f509bf52`. The upstream Windows x64 Release archive exports `?Init@SkGraphics@@SAXXZ` from `skia.lib`. Compiling a call to `SkGraphics::Init()` with Clang targeting `x86_64-w64-windows-gnu` instead produces an undefined reference to `_ZN10SkGraphics4InitEv`. A direct static link against the published archive cannot resolve that call. The port needs either a MinGW-compatible Skia build or an MSVC-built bridge DLL with a C ABI at the Kotlin/Native boundary.

## Windows Skia raster bridge

The Windows workflow builds [KherrySkiaBridge](../experiments/windows-compose-runtime/skia-bridge/) with ClangCL and the pinned Skia archive. The interface in `raster.h` uses opaque handles, fixed-width scalars and caller-owned pixel buffers. Skia object creation, drawing and deallocation stay inside the DLL.

To run the Kotlin/Native pixel check on Windows after building the DLL:

```pwsh
$dll = (Resolve-Path <path-to-KherrySkiaBridge.dll>).Path
.\experiments\windows-compose-runtime\build\bin\mingwX64\debugExecutable\KherryComposeRuntime.exe --skia-smoke $dll
```

The check covers ABI version, bounds rejection, clear and rectangle rendering, BGRA channel order and row padding. A second DLL target, `KherrySkikoNative`, builds the vendored Skiko C++ sources. The workflow calls its existing Surface, Canvas and finalizer symbols directly from Kotlin/Native, then links the `:windowsSkiko` Kotlin bindings against the DLL import library and runs the raster check through the public Skiko API. The DLL and its consumer use x64 Windows calling conventions at the C boundary. Ship the Skia archive’s matching `icudtl.dat` beside the DLL. The Windows Skiko bindings initialize ICU before the first text operation.

The `:windowsComposeGraphics` module compiles the vendored Compose UI geometry, unit, utility, graphics and text sources for mingwX64. Its raster check draws through `androidx.compose.ui.graphics.Canvas` and reads the result through `ImageBitmap.toPixelMap()`. The text check lays out and paints a mixed-direction paragraph with the Skiko font resolver and Windows system fonts.

The `:windowsComposePrerequisites` module compiles Runtime Retain, Lifecycle ViewModel Compose and NavigationEvent from the same source snapshot. Lifecycle ViewModel SavedState resolves at 2.11.0 to match that snapshot.

The Windows build also compiles `compose-ui` and `ui-backhandler`. The Win32 host drives a `CanvasLayersComposeScene` from its message loop, presents Skiko BGRA buffers with GDI, and forwards keyboard, mouse, wheel and touch messages. The window smoke check sends Win32 mouse messages to a Compose node and verifies that the node repaints. It also round-trips Unicode clipboard text.

The `:windowsComposeFoundation` module compiles Foundation, Foundation Layout, Animation and Animation Core for mingwX64. It uses Windows wheel preferences, Windows keyboard shortcuts and the Win32 Unicode clipboard implementation.

The `:windowsComposeMaterial3` module compiles Material3 1.13.0-rc01. Its Windows check round-trips dates through the ICU bridge and clicks a Material3 button using Win32 mouse messages.

The `:windowsPersistence` module compiles the AndroidX Room 2.8.5 and SQLite 2.7.1 Maven source bundles. It links the SQLite 3.50.1 amalgamation through the Windows C ABI, using the same SQLite release embedded by AndroidX SQLite 2.7.1. The Room smoke generates a database implementation with the Room compiler and checks that Unicode data persists after reopening the file. The Skiko build also vendors the Unicode ICU 74.2 internationalization headers matching its Skia archive.

The `:windowsNativeApp` target builds the existing KherryStudio shared UI and storage models against the vendored Windows libraries. Its Actions check packages the EXE with Skiko, bundled SQLite and ICU data, reopens a saved chat in a separate process, checks SSE streaming through Ktor and Node.js against a loopback server, replays the Codex OAuth and streaming fixture, extracts a test PDF using pinned PDFium binaries, starts the Win32 window and tests the close-and-save path. This build is experimental while embedded previews and detached windows are ported.

## Port milestones

1. Finish validating the vendored Skiko Native bridge and install its DLL and import library together with the Kotlin bindings for the Compose build.
2. Verify the Win32 Compose host and extend platform integration for IME, pen, drag and drop, native child windows, and multi-window use.
3. Validate a Foundation sample with text, clickable and scrollable composables. Extend the port to shared app dependencies before adding a Windows Native app build.
