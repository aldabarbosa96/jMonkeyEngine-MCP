param([Parameter(Mandatory)][string]$Root,[Parameter(Mandatory)][string]$Destination,[switch]$WithoutMcp,[string]$BaselinePlugins)
$ErrorActionPreference='Stop'
if(Test-Path -LiteralPath $Destination){throw 'Expected a new cluster directory'}
New-Item -ItemType Directory -Path $Destination | Out-Null
$base=(Resolve-Path "$Root/build/cluster").Path
$packages=@('jme3-core-baselibs','jme3-core','jme3-materialeditor','jme3-scenecomposer','jme3-navmesh-gen','jme3-terrain-editor','jme3-mcp')
$owned=[Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
foreach($module in $packages){
    $files=@(Get-ChildItem "$Root/$module/build/*.nbm")
    if($files.Count -ne 1){throw "Missing or ambiguous package for $module"}
    $archive=if($BaselinePlugins){Join-Path $BaselinePlugins $files[0].Name}else{$files[0].FullName}
    if($BaselinePlugins -and $module -eq 'jme3-terrain-editor' -and !(Test-Path -LiteralPath $archive)){
        $archive=$files[0].FullName # Pre-r14 distributions used the installed SDK terrain module.
    }
    $zip=[IO.Compression.ZipFile]::OpenRead($archive)
    try{
        foreach($entry in $zip.Entries){
            if(!$entry.FullName.StartsWith('netbeans/') -or !$entry.Name){continue}
            $relative=$entry.FullName.Substring(9)
            $null=$owned.Add($relative)
            if($WithoutMcp -and $module -eq 'jme3-mcp'){continue}
            $target=[IO.Path]::GetFullPath([IO.Path]::Combine($Destination,$relative))
            if(!$target.StartsWith($Destination+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase)){throw 'Invalid package path'}
            [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target))|Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry,$target)
        }
    }finally{$zip.Dispose()}
}
foreach($file in Get-ChildItem -LiteralPath $base -Recurse -File){
    $relative=[IO.Path]::GetRelativePath($base,$file.FullName).Replace('\','/')
    if($owned.Contains($relative) -or ($WithoutMcp -and $relative.StartsWith('update_tracking/com-jme3-gde-mcp.'))){continue}
    $target=Join-Path $Destination $relative
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($target))|Out-Null
    [IO.File]::Copy($file.FullName,$target)
}
