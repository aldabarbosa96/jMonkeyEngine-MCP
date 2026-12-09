# PowerShell 7. Uses only the extracted release at runtime, with disposable SDK and client profiles.
param([Parameter(Mandatory)][string]$Archive)
$ErrorActionPreference = 'Stop'
$zip = (Resolve-Path -LiteralPath $Archive).Path
$expected = (Get-Content -LiteralPath "$zip.sha256" -Raw).Split(' ')[0]
if ((Get-FileHash -LiteralPath $zip).Hash -ne $expected) { throw 'Checksum mismatch' }
$contents = [IO.Compression.ZipFile]::OpenRead($zip)
try {
    $roots = @('jmonkeyplatform','launcher','licenses','license-jme.txt','Connect-MCP.cmd','README.md')
    foreach ($entry in $contents.Entries) {
        $name = $entry.FullName
        if ($name.Split('/')[0] -notin $roots -or $name -match '(?:^|/)(?:\.git|\.claude|\.codex|testuserdir|nbproject/private|tour-frames|launcher-smoke-[^/]+)(?:/|$)|\.stackdump$') {
            throw "Unexpected release content: $name"
        }
    }
} finally { $contents.Dispose() }
$run = Join-Path ([IO.Path]::GetTempPath()) ('jme package ' + [guid]::NewGuid().ToString('N'))
$bundle = Join-Path $run 'Windows x64'
[IO.Compression.ZipFile]::ExtractToDirectory($zip, $bundle)
$env:CODEX_HOME = (New-Item -ItemType Directory "$run/codex").FullName
$env:CLAUDE_CONFIG_DIR = (New-Item -ItemType Directory "$run/claude").FullName
$env:JME_SDK_USERDIR = "$run/sdk-profile"
$env:JME_MCP_TOKEN = ''
$env:JAVA_HOME = ''
$prefs = New-Item -ItemType Directory -Force "$env:JME_SDK_USERDIR/config/Preferences/com/jme3/gde"
$projects = New-Item -ItemType Directory "$run/projects"
@("projects_path=$($projects.FullName.Replace('\','/'))",'use_lwjgl_canvas=false') | Set-Content "$prefs/core.properties" -Encoding utf8NoBOM
Push-Location $bundle
try {
    foreach ($client in 'codex','claude') {
        & .\Connect-MCP.cmd $client
        if ($LASTEXITCODE) { throw "$client registration failed" }
        $registration = (& $client mcp get jme-windows | Out-String)
        if ($LASTEXITCODE -or !$registration.Contains("$bundle\launcher\jme-mcp.jar")) { throw "$client registered the wrong JAR" }
    }
    $env:JME_SDK_EXECUTABLE = (Resolve-Path '.\jmonkeyplatform\bin\jmonkeyplatform64.exe').Path
    $info = [Diagnostics.ProcessStartInfo]::new((Resolve-Path '.\jmonkeyplatform\jdk\bin\java.exe').Path)
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.RedirectStandardOutput = $true
    $info.ArgumentList.Add('-jar')
    $info.ArgumentList.Add((Resolve-Path '.\launcher\jme-mcp.jar').Path)
    $bridge = [Diagnostics.Process]::Start($info)
    function Invoke-Rpc($id, $method, $parameters) {
        $bridge.StandardInput.WriteLine((@{jsonrpc='2.0';id=$id;method=$method;params=$parameters} | ConvertTo-Json -Depth 9 -Compress))
        $reply = $bridge.StandardOutput.ReadLineAsync().WaitAsync([TimeSpan]::FromSeconds(140)).GetAwaiter().GetResult() | ConvertFrom-Json
        if ($null -eq $reply -or $reply.id -ne $id -or $reply.error -or $reply.result.isError) { throw ("$method failed: " + ($reply | ConvertTo-Json -Depth 6)) }
        return $reply.result
    }
    $null = Invoke-Rpc 1 initialize @{protocolVersion='2025-11-25';capabilities=@{};clientInfo=@{name='windows-release-test';version='1'}}
    $bridge.StandardInput.WriteLine('{"jsonrpc":"2.0","method":"notifications/initialized"}')
    $tools = (Invoke-Rpc 2 'tools/list' @{}).tools.name
    foreach ($name in 'open_scene','open_material','open_terrain') { if ($name -notin $tools) { throw "Missing $name" } }
    if (Test-Path "$env:JME_SDK_USERDIR/lock") { throw 'Tool discovery opened the SDK' }
    $project = New-Item -ItemType Directory "$projects/Synthetic"
    $assets = New-Item -ItemType Directory "$project/assets"
    'assets.folder.name=assets' | Set-Content "$project/assets.jmp"
    $material = "$assets/Probe.j3m"
    "Material Probe : Common/MatDefs/Misc/Unshaded.j3md {`n MaterialParameters {`n }`n}" | Set-Content $material
    $null = Invoke-Rpc 3 'tools/call' @{name='open_material';arguments=@{path=$material}}
    $null = Invoke-Rpc 4 'tools/call' @{name='create_scene';arguments=@{project=$assets.FullName.Replace('\','/');asset='Probe.j3o'}}
    $null = Invoke-Rpc 5 'tools/call' @{name='close_scene';arguments=@{}}
    $scene = (Resolve-Path "$assets/Probe.j3o").Path
    $opened = Invoke-Rpc 6 'tools/call' @{name='open_scene';arguments=@{path=$scene}}
    if ($opened.structuredContent.path -ne $scene) { throw 'Unexpected scene' }
    $null = Invoke-Rpc 7 'tools/call' @{name='get_scene_tree';arguments=@{limit=2}}
    Write-Output "PASS: package inventory, both registrations, $($tools.Count) tools, synthetic scene created and reopened."
} finally {
    if ($bridge) { $bridge.StandardInput.Close(); if (!$bridge.WaitForExit(5000)) { $bridge.Kill() } }
    # Close only processes attached to this unique test profile.
    Get-CimInstance Win32_Process -Filter "Name='jmonkeyplatform64.exe' OR Name='nbexec64.exe'" |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains($env:JME_SDK_USERDIR) } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -ErrorAction SilentlyContinue }
    Pop-Location
    Write-Output "Test installation: $run"
}
