# PowerShell 7. Uses only the extracted release at runtime, with disposable SDK and client profiles.
param([Parameter(Mandatory)][string]$Archive, [switch]$KeepInstall)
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
$tempRoot = (Get-Item -LiteralPath ([IO.Path]::GetTempPath())).FullName
$runName = 'jme package ' + [guid]::NewGuid().ToString('N')
$run = (New-Item -ItemType Directory -Path (Join-Path $tempRoot $runName)).FullName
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
$passed = $false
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
    $script:requestId = 2
    function Invoke-EditorTool([string]$name, [hashtable]$arguments = @{}) {
        $script:requestId++
        try {
            $result = Invoke-Rpc $script:requestId 'tools/call' @{name=$name;arguments=$arguments}
            if ($null -ne $result.structuredContent) { return $result.structuredContent }
            return ($result.content[0].text | ConvertFrom-Json)
        } catch { throw "$name failed: $_" }
    }
    $assetRoot = $assets.FullName.Replace('\','/')
    $null = Invoke-EditorTool open_material @{path=$material}
    $null = Invoke-EditorTool set_material_scalar @{parameter='PointSize';value=7}
    $null = Invoke-EditorTool save_material
    $null = Invoke-EditorTool close_material
    $null = Invoke-EditorTool open_material @{path=$material}
    $source = Invoke-EditorTool get_material_source
    if ($source.text -notmatch '(?m)^\s*PointSize\s*:\s*7(?:\.0+)?\s*$') { throw 'Material lost PointSize after reopening' }
    $null = Invoke-EditorTool close_material

    $null = Invoke-EditorTool create_scene @{project=$assetRoot;asset='Probe.j3o'}
    $null = Invoke-EditorTool create_node @{name='SavedMarker'}
    $null = Invoke-EditorTool save_scene
    $null = Invoke-EditorTool close_scene
    $scene = (Resolve-Path "$assets/Probe.j3o").Path
    $opened = Invoke-EditorTool open_scene @{path=$scene}
    if ($opened.path -ne $scene) { throw 'Unexpected scene' }
    $tree = Invoke-EditorTool get_scene_tree @{limit=16}
    if ('SavedMarker' -notin $tree.items.name) { throw 'Scene lost its node after reopening' }
    $null = Invoke-EditorTool close_scene

    $null = Invoke-EditorTool create_terrain @{project=$assetRoot;asset='Plateau.j3o';mode='flat';size=33;patchSize=17;alphaSize=32}
    $points = @(,@(8,8))
    $null = Invoke-EditorTool sculpt_terrain @{brush='level';height=8;precise=$true;radius=4;strength=1;points=$points}
    $null = Invoke-EditorTool save_terrain
    $null = Invoke-EditorTool close_terrain
    $null = Invoke-EditorTool open_terrain @{path=(Resolve-Path "$assets/Plateau.j3o").Path}
    $sample = Invoke-EditorTool sample_terrain_heights @{points=$points}
    if ($sample.samples.Count -ne 1 -or $sample.samples[0].height -ne 8) { throw 'Terrain lost its sculpted height after reopening' }
    $null = Invoke-EditorTool close_terrain
    Write-Output "PASS: package inventory, both registrations, $($tools.Count) tools, scene node, material parameter and terrain height persisted."
    $passed = $true
} catch {
    $log = Join-Path $env:JME_SDK_USERDIR 'var/log/messages.log'
    if (Test-Path -LiteralPath $log) {
        Get-Content -LiteralPath $log -Tail 180 | Select-String 'Exception|Error|WARNING|SEVERE|Renderer|OpenGL|OpenAL' | Out-Host
    }
    throw
} finally {
    if ($bridge) { $bridge.StandardInput.Close(); if (!$bridge.WaitForExit(5000)) { $bridge.Kill() } }
    # Close only processes attached to this unique test profile.
    Get-CimInstance Win32_Process -Filter "Name='jmonkeyplatform64.exe' OR Name='nbexec64.exe'" |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains($env:JME_SDK_USERDIR) } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -ErrorAction SilentlyContinue }
    Pop-Location
    # The extracted release is about 1.4 GB. Keep it only to inspect a failure, or when asked.
    if ($passed -and !$KeepInstall) {
        $target = Get-Item -LiteralPath $run
        if ($target.Name -cne $runName -or $target.Parent.FullName -ne $tempRoot.TrimEnd('\') -or
                ($target.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw "Unexpected cleanup directory: $run"
        }
        for ($attempt = 0; $attempt -lt 10 -and (Test-Path -LiteralPath $run); $attempt++) {
            Remove-Item -LiteralPath $run -Recurse -Force -ErrorAction SilentlyContinue
            if (Test-Path -LiteralPath $run) { Start-Sleep -Seconds 1 }
        }
        if (Test-Path -LiteralPath $run) { Write-Warning "Could not remove test installation: $run" }
    } else {
        Write-Output "Test installation: $run"
    }
}
