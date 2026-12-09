# jMonkeyEngine MCP for Windows x64

Open scenes, edit materials and sculpt terrain in the native jMonkeyEngine SDK from Codex or Claude Code. The bridge discovers tools with the editor closed and opens the bundled SDK when needed.

**Download the asset ending in `-windows-x64.zip`** for the complete desktop application, the installed MCP plugin, its stdio launcher and Java 25. The GitHub-generated source archives are for developers.

1. Extract the complete Windows ZIP to a writable folder such as `C:\jme-mcp`.
2. Open `jmonkeyplatform\bin\jmonkeyplatform64.exe` once to finish first-time SDK setup.
3. In the extracted folder, run `.\Connect-MCP.cmd codex` or `.\Connect-MCP.cmd claude` with the corresponding client CLI installed.
4. Start a new chat and ask it to open an existing scene in your own jMonkeyEngine project. Give the absolute path to the `.j3o` file.

The accompanying `.sha256` file contains the SHA-256 digest of the Windows archive. In PowerShell, use `Get-FileHash .\<archive-name>.zip` to compare it.
