param(
    [Parameter(Mandatory)][ValidateSet('codex','claude')][string]$Client,
    [switch]$AlreadyOpen
)
# Generate the entire fixture locally. Model clients see only synthetic test assets.
$ErrorActionPreference='Stop'
$root=(Resolve-Path "$PSScriptRoot/../../..").Path
$java=(Resolve-Path "$env:JAVA_HOME/bin/java.exe").Path
$jar=(Resolve-Path "$root/build/launcher/jme-mcp.jar").Path
$profile=Join-Path ([IO.Path]::GetTempPath()) ('bridge-client-'+$Client+'-'+[guid]::NewGuid().ToString('N'))
$prefs=New-Item -ItemType Directory -Force "$profile/config/Preferences/com/jme3/gde"
$projects=New-Item -ItemType Directory "$profile/projects"
$project=New-Item -ItemType Directory "$projects/Synthetic"
$null=New-Item -ItemType Directory "$project/assets/Materials","$project/assets/Scenes"
'assets.folder.name=assets' | Set-Content "$project/assets.jmp"
"Material Probe : Common/MatDefs/Misc/Unshaded.j3md {`n MaterialParameters {`n }`n}" | Set-Content "$project/assets/Materials/Probe.j3m"
@("projects_path=$($projects.FullName.Replace('\','/'))","use_lwjgl_canvas=false") | Set-Content "$prefs/core.properties" -Encoding utf8NoBOM
$env:JME_SDK_USERDIR=$profile
$env:JME_MCP_TOKEN=''
$env:JME_SDK_EXECUTABLE=''
$assets="$project/assets".Replace('\','/')
$names=@('open_scene','create_scene','close_scene','create_terrain','close_terrain','create_node','transform_object','save_scene','open_material','set_material_scalar','get_material_source','save_material','open_terrain','sample_terrain_heights')
$prompt="Use only jme MCP. This test project has exclusively synthetic data. Open material by path '$assets/Materials/Probe.j3m', set PointSize=9, verify with get_material_source, save_material. With project '$assets' create_scene asset Scenes/Test.j3o, close_scene, open_scene by absolute path. Create a node NativeClientProbe, move its returned id to [4,5,6], save_scene. In that same project create_terrain asset Scenes/Flat.j3o mode flat size 33 patchSize 17 alphaSize 32, close_terrain with onModified save, then open_terrain by absolute path and sample_terrain_heights at [[8,8]]. Report the height. Perform every operation. Use no other tools."
Write-Output "Test profile $profile"
function Get-TestSdk {
    Get-CimInstance Win32_Process -Filter "Name='nbexec64.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine.Replace('/','\').Contains($profile) }
}
Push-Location $profile
try {
    if($AlreadyOpen) {
        $info=[Diagnostics.ProcessStartInfo]::new("$root/netbeans/platform/lib/nbexec64.exe")
        $info.UseShellExecute=$false
        $clusters=@("$root/build/cluster") + @('extide','groovy','harness','ide','java','nb','platform' | ForEach-Object {"$root/netbeans/$_"})
        $extra=((Get-Content "$root/nbproject/project.properties" | Where-Object {$_ -like 'run.args.extra=*'}) -replace '^run.args.extra=','').Replace('\=','=')
        foreach($arg in (@('--jdkhome',$env:JAVA_HOME,'--userdir',$profile,'--branding','jmonkeyplatform','--clusters',($clusters -join ';')) + $extra.Split(' ',[StringSplitOptions]::RemoveEmptyEntries))) {$info.ArgumentList.Add($arg)}
        $manual=[Diagnostics.Process]::Start($info)
        $deadline=[DateTime]::UtcNow.AddSeconds(90)
        while(!(Test-Path "$profile/lock")) {
            if($manual.HasExited -or [DateTime]::UtcNow -gt $deadline){throw 'Independent SDK failed to start'}
            Start-Sleep -Milliseconds 250
        }
    }
    $log="$profile/client.jsonl"
    if($Client -eq 'claude') {
        @{mcpServers=@{jme=@{type='stdio';command=$java;args=@('-jar',$jar);env=@{JME_SDK_USERDIR=$profile;JME_MCP_TOKEN=''}}}} | ConvertTo-Json -Depth 6 | Set-Content "$profile/mcp.json"
        $allowed=($names | ForEach-Object {"mcp__jme__$_"}) -join ','
        & claude -p --verbose --output-format stream-json --no-session-persistence --strict-mcp-config --mcp-config "$profile/mcp.json" --tools '' --permission-mode dontAsk --allowedTools $allowed -- $prompt > $log
    } else {
        $command='mcp_servers.jme.command="'+$java.Replace('\','/')+'"'
        $argsConfig='mcp_servers.jme.args=["-jar","'+$jar.Replace('\','/')+'"]'
        $enabled='mcp_servers.jme.enabled_tools=['+(($names | ForEach-Object {'"'+$_+'"'}) -join ',')+']'
        $profileConfig='mcp_servers.jme.env.JME_SDK_USERDIR="'+$profile.Replace('\','/')+'"'
        & codex exec --json --ignore-user-config --ephemeral --skip-git-repo-check -s read-only -c $command -c $argsConfig -c $profileConfig -c $enabled -c 'mcp_servers.jme.default_tools_approval_mode="approve"' -c 'mcp_servers.jme.tool_timeout_sec=150' -- $prompt > $log
    }
    if($LASTEXITCODE){throw "Client exited $LASTEXITCODE. See $log"}
    $completed=@{}
    $requested=@{}
    $confirmedPid=$null
    foreach($row in (Get-Content $log | ConvertFrom-Json)) {
        if($Client -eq 'codex') {
            $item=$row.item
            if($row.type -eq 'item.completed' -and $item.type -eq 'mcp_tool_call' -and
                    $item.status -eq 'completed' -and !$item.error -and $item.result.content) {
                $completed[$item.tool]=$item.result.content[0].text
                if($item.tool -eq 'open_scene') {$confirmedPid=$item.result.structured_content.sdkPid}
            }
        } else {
            foreach($block in $row.message.content) {
                if($block.type -eq 'tool_use') {$requested[$block.id]=$block.name -replace '^mcp__jme__',''}
                if($block.type -eq 'tool_result' -and !$block.is_error -and $requested.ContainsKey($block.tool_use_id)) {
                    $completed[$requested[$block.tool_use_id]]=$block.content[0].text
                }
            }
        }
    }
    foreach($name in $names){if(!$completed.ContainsKey($name)){throw "Missing successful operation $name in $log"}}
    $sample=($completed['sample_terrain_heights'] | ConvertFrom-Json).samples[0]
    if($sample.x -ne 8 -or $sample.z -ne 8 -or $sample.height -ne 0){throw 'Unexpected terrain sample'}
    if((Get-Content "$assets/Materials/Probe.j3m" -Raw) -notmatch 'PointSize\s*:\s*9'){throw 'Material change was not saved'}
    $processes=@(Get-TestSdk)
    if($AlreadyOpen -and ($processes.Count -ne 1 -or $processes[0].ProcessId -ne $manual.Id)){throw 'Independent SDK window changed'}
    if($processes.Count -eq 1){$confirmedPid=$processes[0].ProcessId}
    if(!$confirmedPid -or $processes.Count -gt 1){throw 'Unexpected SDK process'}
    Write-Output "PASS $Client alreadyOpen=$AlreadyOpen SDK PID $confirmedPid. See $log"
} finally {
    Pop-Location
    # Only the SDK that owns this run's unique profile belongs to this test.
    Get-TestSdk | ForEach-Object { Stop-Process -Id $_.ProcessId -ErrorAction SilentlyContinue }
}
