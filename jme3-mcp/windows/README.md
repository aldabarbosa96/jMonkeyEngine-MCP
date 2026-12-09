# jMonkeyEngine MCP for Windows x64

This independent distribution includes the jMonkeyEngine SDK with Scene Composer, Material Editor and Terrain Editor, the installed MCP plugin, its Java launcher and a Windows x64 JDK 25.

## First use

1. Extract the **entire ZIP** to a short, permanent folder you can write to, such as `C:\jme-mcp`. Keep the folders together. The client stores absolute paths.
2. Open `jmonkeyplatform\bin\jmonkeyplatform64.exe`. Complete the first-run projects-folder dialog if it appears. You can leave the window open or close it.
3. Open a terminal in the extracted folder. Run the command for each installed client you want to connect.

| Client CLI on PATH | Register once | Check registration |
| --- | --- | --- |
| Codex | `.\Connect-MCP.cmd codex` | `codex mcp get jme-windows` |
| Claude Code | `.\Connect-MCP.cmd claude` | `claude mcp get jme-windows` |

4. Start a new chat and ask it to open an existing scene in your own jMonkeyEngine project. Give the absolute path to the `.j3o` file.

The client discovers tools while the editor is closed. The first editor operation starts the bundled SDK or connects to its open window. The bundle uses a dedicated SDK profile. You can also open a material by its absolute `.j3m` path or a terrain by its project `.j3o` path. Authentication is automatic. Codex and Claude Code each require their own installation and account.

## Moving or removing the bundle

Close the SDK and save your projects first. Remove the registration with `codex mcp remove jme-windows` or `claude mcp remove --scope user jme-windows`. After moving or replacing the extracted folder, run the registration command again. Keep your own projects outside the distribution folder. Save edits before ending a Windows `codex exec --ephemeral` session, which can close the SDK process it started.
