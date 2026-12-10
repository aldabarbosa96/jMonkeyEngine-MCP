# jMonkeyEngine MCP

Use Codex or Claude Code to edit jMonkeyEngine projects in the native SDK. The Java MCP launcher starts the bundled SDK on the first editor operation and reuses an open window with the same profile. Authentication is automatic.

| Editor | What you can do | Example request |
| --- | --- | --- |
| [Scene Composer](jme3-mcp/SCENE_COMPOSER.md) | Create scene hierarchies, configure lights, physics and animation, and inspect the viewport. | “Open my scene, add a node named Entrance and save it.” |
| [Material Editor](jme3-mcp/MATERIAL_EDITOR.md) | Inspect material definitions, edit parameters and textures, and preview changes. | “Open my material, change its Color parameter to blue and save it.” |
| [Terrain Editor](jme3-mcp/TERRAIN_EDITOR.md) | Create terrain, sculpt heights, paint texture layers and sample the result. | “Open my terrain, level a patch around grid point (8, 8) and report its saved height.” |

## Install on Windows x64

1. Download the asset ending in **`-windows-x64.zip`** from the [latest release](https://github.com/aldabarbosa96/jMonkeyEngine-MCP/releases/latest). It contains the SDK desktop application, the installed MCP plugin, its launcher and JDK 25. The accompanying `.sha256` file lets you verify the download.
2. Extract the whole ZIP to a permanent, writable folder. Open `jmonkeyplatform\bin\jmonkeyplatform64.exe` once and choose your projects folder if prompted.
3. From the extracted folder, run `.\Connect-MCP.cmd codex` or `.\Connect-MCP.cmd claude` with the corresponding client CLI installed.
4. Start a new chat and give the client an absolute path to a project asset, for example “Open `C:\Games\MyProject\assets\Scenes\Level.j3o` and list its objects.”

The ZIP runs its own copy of the SDK with a dedicated profile, even if you already have the SDK installed. For registration checks, moving the installation or uninstalling, see the [Windows guide](jme3-mcp/windows/README.md).

## How the MCP integrates with the SDK

The [jMonkeyEngine SDK](https://github.com/jMonkeyEngine/sdk) provides the desktop application and the three editors. This fork adds the [Java MCP server](jme3-mcp/src/com/jme3/gde/mcp), which runs inside the SDK, and a [stdio launcher](jme3-mcp/launcher) that connects Codex and Claude Code to it. The fork also extends the native editor modules so tools can act on the open document, use the editor’s undo history where supported, and save through the SDK. Building these components together keeps the plugin and the editor APIs in the Windows ZIP compatible.

## Development and support

- [Build from source](jme3-mcp/README.md) with JDK 25. Developers integrating into a compatible SDK can build the separate plugin ZIP with `.\gradlew.bat mcpDistribution`.
- [Acceptance tests](jme3-mcp/ACCEPTANCE.md) cover the editor tools. The [Windows release workflow](.github/workflows/mcp-windows.yml) checks the extracted package with synthetic project assets before publishing.
- [Report an MCP issue](https://github.com/aldabarbosa96/jMonkeyEngine-MCP/issues) with your release tag, client, affected editor and steps to reproduce.

See the [project license](license-jme.txt) and the bundled license notices.
