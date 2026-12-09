param([ValidateSet('panel','canvas')][string]$Viewport = 'panel', [switch]$SceneComposerOnly, [switch]$MediaOnly, [switch]$ProcessingOnly, [switch]$WithoutNavigation, [switch]$ReliabilityOnly, [switch]$Packaged, [switch]$ClientAcceptance, [string]$UpdateFrom, [switch]$OccupiedPort, [switch]$TerrainDocumentsOnly, [switch]$TerrainAcceptance, [switch]$TerrainUpgrade, [switch]$TerrainOnly, [switch]$MaterialOnly, [switch]$MaterialDocumentsOnly, [switch]$MaterialMapsOnly, [switch]$KeepRun, [ValidateRange(1,1000)][int]$KeepRuns = 10)
$ErrorActionPreference = 'Stop'
if ($PSVersionTable.PSVersion.Major -lt 7) { throw 'Use PowerShell 7 or later.' }
$root = (Resolve-Path "$PSScriptRoot/../../..").Path
$jdk = Join-Path $env:JAVA_HOME 'bin'
$cluster = Join-Path $root 'build/cluster'
$module = Join-Path $cluster 'modules/com-jme3-gde-mcp.jar'
if (!(Test-Path $module)) { throw 'Build the SDK with gradlew.bat buildSdk first.' }
$regression = Join-Path $root 'jme3-mcp/build/regression'
# Each run holds a full editor profile (and a packaged SDK for distribution checks). Keep only the newest ones.
if (Test-Path $regression) {
    Get-ChildItem -LiteralPath $regression -Directory | Sort-Object CreationTimeUtc -Descending |
        Select-Object -Skip ($KeepRuns - 1) | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
}
$run = Join-Path $regression ([Guid]::NewGuid().ToString('N'))
$passed = $false
$sourceCluster=$cluster
$previousPlugins=$null
if($UpdateFrom -and [IO.Path]::GetExtension($UpdateFrom) -eq '.zip'){
    $baseline=Join-Path $run 'baseline'
    Expand-Archive -LiteralPath $UpdateFrom -DestinationPath $baseline
    $previousPlugins=Join-Path $baseline 'plugins'
    $UpdateFrom=Join-Path $previousPlugins 'com-jme3-gde-mcp.nbm'
}
if($Packaged -or $UpdateFrom){
    $cluster=Join-Path $run 'sdk-cluster'
    & "$PSScriptRoot/package-cluster.ps1" -Root $root -Destination $cluster -WithoutMcp:([bool]$UpdateFrom) -BaselinePlugins $previousPlugins
}
$modules = Join-Path $run 'modules'
$classes = Join-Path $run 'classes'
$prefs = Join-Path $run 'config/Preferences/com/jme3/gde'
foreach ($dir in @("$modules/ext/qa-mcp", $classes, $prefs, "$run/config/Modules", "$run/projects")) {
    New-Item -Type Directory -Force $dir | Out-Null
}
@("projects_path=$($run.Replace('\','/'))/projects", "use_lwjgl_canvas=$(($Viewport -eq 'canvas').ToString().ToLowerInvariant())") | Set-Content "$prefs/core.properties" -Encoding utf8NoBOM
Copy-Item "$PSScriptRoot/local-jme-qa.xml" "$run/config/Modules/"
Copy-Item "$sourceCluster/modules/ext/mcp/*.jar" "$modules/ext/qa-mcp/"
$manifest = @(
    'Manifest-Version: 1.0'
    'OpenIDE-Module: local.jme.qa'
    'OpenIDE-Module-Public-Packages: -'
    'OpenIDE-Module-Install: qa/Probe.class'
    'OpenIDE-Module-Module-Dependencies: org.netbeans.modules.autoupdate.services,'
    '  com.jme3.gde.core/1,'
    '  com.jme3.gde.core.baselibs/1, com.jme3.gde.scenecomposer/1,'
    '  com.jme3.gde.materials/1, org.netbeans.modules.projectapi/1,'
    '  org.netbeans.modules.projectuiapi/1, org.netbeans.modules.projectuiapi.base/1,'
    '  org.openide.awt, org.openide.filesystems, org.openide.loaders,'
    '  org.openide.modules, org.openide.nodes, org.openide.util,'
    '  org.openide.util.lookup, org.openide.util.ui, org.openide.windows'
    'Class-Path: '
)
$manifest += Get-ChildItem "$modules/ext/qa-mcp" -Name | ForEach-Object { "  ext/qa-mcp/$_" }
($manifest + '') | Set-Content "$run/manifest.mf" -Encoding ascii
$paths = @('build/cluster/modules', 'netbeans/platform/core', 'netbeans/platform/lib',
    'netbeans/platform/modules', 'netbeans/ide/modules', 'jme3-core-baselibs/release/modules/ext')
$cp = @(foreach ($path in $paths) { "$root/$path/*" }) + "$modules/ext/qa-mcp/*"
& "$jdk/javac" -proc:none -cp ($cp -join ';') -d $classes "$PSScriptRoot/Probe.java" "$PSScriptRoot/TerrainDocumentProbe.java" "$PSScriptRoot/ProcessingProbe.java" "$PSScriptRoot/ConstructionProbe.java" "$PSScriptRoot/FixtureProjectFactory.java" "$PSScriptRoot/ReliabilityProbe.java" "$PSScriptRoot/MaterialWorkflowProbe.java" "$PSScriptRoot/DistributionProbe.java"
if ($LASTEXITCODE) { throw 'Failed to compile the test module.' }
New-Item -ItemType Directory -Force "$classes/META-INF/services" | Out-Null
'qa.FixtureProjectFactory' | Set-Content "$classes/META-INF/services/org.netbeans.spi.project.ProjectFactory" -Encoding ascii
Copy-Item "$PSScriptRoot/stereo-silence.ogg" "$classes/qa/stereo-silence.ogg"
& "$jdk/jar" cfm "$modules/local-jme-qa.jar" "$run/manifest.mf" -C $classes .
if ($LASTEXITCODE) { throw 'Failed to package the test module.' }

$launcher = [Diagnostics.ProcessStartInfo]::new("$root/netbeans/platform/lib/nbexec64.exe")
$launcher.UseShellExecute = $false
# The original eight-tool MVP always listened on 8765. Reserve it before its migration test.
$requestedPort=if($UpdateFrom -and !$previousPlugins){8765}else{0}
$listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, $requestedPort)
$listener.Start()
$port=$listener.LocalEndpoint.Port
$launcher.ArgumentList.Add("-J-Djme.mcp.port=$port")
if(!$OccupiedPort){$listener.Stop()}
if($MaterialMapsOnly){$launcher.ArgumentList.Add('-J-Djme.qa.materialMapsOnly=true')}
if($MaterialDocumentsOnly){$launcher.ArgumentList.Add('-J-Djme.qa.materialDocumentsOnly=true')}
if($TerrainDocumentsOnly){$launcher.ArgumentList.Add('-J-Djme.qa.terrainDocumentsOnly=true')}
if($TerrainAcceptance){$launcher.ArgumentList.Add('-J-Djme.qa.terrainAcceptance=true')}
if($TerrainOnly){$launcher.ArgumentList.Add('-J-Djme.qa.terrainOnly=true')}
if($MaterialOnly){$launcher.ArgumentList.Add('-J-Djme.qa.materialOnly=true')}
if($ReliabilityOnly){$launcher.ArgumentList.Add('-J-Djme.qa.reliabilityOnly=true')}
if($ClientAcceptance){$launcher.ArgumentList.Add('-J-Djme.qa.clients=true')}
if($UpdateFrom){
    if($TerrainUpgrade){
        $launcher.ArgumentList.Add('-J-Djme.qa.terrainUpgrade=true')
        $launcher.ArgumentList.Add("-J-Djme.qa.coreUpdate=$((Resolve-Path "$root/jme3-core/build/com-jme3-gde-core.nbm").Path)")
    }
    elseif($previousPlugins){$launcher.ArgumentList.Add("-J-Djme.qa.materialUpdate=$((Resolve-Path "$root/jme3-materialeditor/build/com-jme3-gde-materials.nbm").Path)")}
    $launcher.ArgumentList.Add("-J-Djme.qa.previous=$((Resolve-Path -LiteralPath $UpdateFrom).Path)")
    $launcher.ArgumentList.Add("-J-Djme.qa.current=$((Resolve-Path "$root/jme3-mcp/build/com-jme3-gde-mcp.nbm").Path)")
}
if ($SceneComposerOnly -or $MediaOnly) { $launcher.ArgumentList.Add('-J-Djme.qa.sceneComposerOnly=true') }
if ($MediaOnly) { $launcher.ArgumentList.Add('-J-Djme.qa.mediaOnly=true') }
if ($ProcessingOnly) { $launcher.ArgumentList.Add('-J-Djme.qa.processingOnly=true') }
if ($WithoutNavigation) {
    $launcher.ArgumentList.Add('-J-Djme.qa.noNavigation=true')
    (Get-Content "$cluster/config/Modules/com-jme3-gde-nmgen.xml" -Raw).Replace('name="enabled">true','name="enabled">false') |
        Set-Content "$run/config/Modules/com-jme3-gde-nmgen.xml" -Encoding utf8NoBOM
}
$launcher.WorkingDirectory = $root
$launcher.Environment['JME_MCP_TOKEN'] = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
$clusters = @($cluster) + @(foreach ($name in 'extide','groovy','harness','ide','java','nb','platform') { "$root/netbeans/$name" })
$extra = (Get-Content "$root/nbproject/project.properties" | Where-Object { $_ -like 'run.args.extra=*' }) -replace '^run.args.extra=', ''
foreach ($argument in (@('--jdkhome',$env:JAVA_HOME,'--userdir',$run,'--branding','jmonkeyplatform','--clusters',($clusters -join ';')) + $extra.Replace('\=','=').Split(' ',[StringSplitOptions]::RemoveEmptyEntries))) {
    $launcher.ArgumentList.Add($argument)
}
$process = [Diagnostics.Process]::Start($launcher)
try {
    if($OccupiedPort){
        $deadline=[DateTime]::UtcNow.AddSeconds(90)
        while(!(Select-String -LiteralPath "$run/var/log/messages.log" -SimpleMatch 'Retrying in five seconds' -Quiet -ErrorAction SilentlyContinue)){
            if($process.HasExited -or [DateTime]::UtcNow -gt $deadline){throw 'Missing port recovery diagnostic'}
            Start-Sleep -Milliseconds 250
        }
        $listener.Stop()
    }
    if($ClientAcceptance){ & "$PSScriptRoot/clients.ps1" -Run $run -Port $port -Token $launcher.Environment['JME_MCP_TOKEN'] -Process $process }
    if (!$process.WaitForExit(300000)) { throw "Editor test timed out. See $run/var/log/messages.log" }
    for($i=0;$UpdateFrom -and $i -lt 5 -and (Get-Content "$run/regression.log" -Tail 1) -eq 'RESTART DISTRIBUTION';$i++){
        Copy-Item "$run/regression.log" "$run/distribution-$i.log"
        $completed=@(Get-ChildItem "$run/distribution-finished-*").Count
        $process.Dispose()
        $process=[Diagnostics.Process]::Start($launcher)
        if(!$process.WaitForExit(150000)){throw 'Distribution restart timed out'}
        # The Windows bootstrapper can exit after starting the updater and its successor JVM.
        $deadline=[DateTime]::UtcNow.AddSeconds(120)
        while(@(Get-ChildItem "$run/distribution-finished-*").Count -le $completed){
            if((Get-Content "$run/regression.log" -Tail 1 -ErrorAction SilentlyContinue) -eq 'FAIL'){throw "Distribution check failed. See $run"}
            if([DateTime]::UtcNow -gt $deadline){throw "No post-restart report. See $run"}
            Start-Sleep -Milliseconds 250
        }
    }
    if(($TerrainOnly -or $TerrainDocumentsOnly -or $TerrainAcceptance) -and (Select-String -LiteralPath "$run/var/log/messages.log" -Pattern 'SEVERE \[com\.jme3\.gde\.core\.scene\.SceneApplication\]|Cannot recompile shader source|Failed to compile shader' -Quiet)){
        throw "Terrain render shader failure. See $run/var/log/messages.log"
    }
    $report = @(Get-Content "$run/regression.log")
    $report
    $expected = if ($TerrainAcceptance) { 'PASS TERRAIN ACCEPTANCE' } elseif ($TerrainDocumentsOnly) { 'PASS TERRAIN DOCUMENTS' } elseif ($TerrainOnly) { 'PASS TERRAIN EDITOR' } elseif ($MaterialMapsOnly) { 'PASS MATERIAL MAPS' } elseif ($MaterialDocumentsOnly) { 'PASS MATERIAL DOCUMENTS' } elseif ($MaterialOnly) { 'PASS MATERIAL EDITOR' } elseif ($UpdateFrom) { 'PASS DISTRIBUTION' } elseif ($ReliabilityOnly) { 'PASS RELIABILITY' } elseif ($ProcessingOnly) { 'PASS PROCESSING' } elseif ($MediaOnly) { 'PASS MEDIA AND ANIMATION' } elseif ($SceneComposerOnly) { 'PASS SCENE COMPOSER' } else { 'PASS ALL' }
    if ($report[-1] -ne $expected -or $process.ExitCode -ne 0) { throw "Editor regression failed. See $run" }
    $passed = $true
} finally {
    $listener.Stop()
    if (!$process.HasExited) { $process.Kill($true) }
    $process.Dispose()
    # A passing run keeps its logs, scenes and captures; the rebuildable SDK copy and caches go. Failed runs stay whole.
    if ($passed -and !$KeepRun) {
        foreach ($heavy in 'sdk-cluster', 'baseline', 'modules', 'classes', 'var/cache') {
            Remove-Item -LiteralPath (Join-Path $run $heavy) -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
}
