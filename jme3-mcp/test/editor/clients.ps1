param([string]$Run,[int]$Port,[string]$Token,[Diagnostics.Process]$Process)
$ErrorActionPreference='Stop'
$deadline=[DateTime]::UtcNow.AddMinutes(4)
while(!(Test-Path "$Run/clients.ready")){
    if($Process.HasExited -or [DateTime]::UtcNow -gt $deadline){throw "Client fixture unavailable. See $Run/regression.log"}
    Start-Sleep -Milliseconds 250
}
$work=New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) ("jme-cli-"+[guid]::NewGuid().ToString('N')))
$oldToken=$env:JME_MCP_TOKEN
Push-Location $work.FullName
try{
    $env:JME_MCP_TOKEN=$Token
    $oldPort=$env:JME_MCP_PORT
    try {
        $env:JME_MCP_PORT=[string]$Port
        & py -3 "$PSScriptRoot/../test_transport.py" *> "$Run/wire.log"
        if($LASTEXITCODE){throw "Transport regression failed. See $Run/wire.log"}
    } finally { $env:JME_MCP_PORT=$oldPort }
    $url="http://127.0.0.1:$Port/mcp"
    $tools=@('get_scene_tree','create_node','save_scene','list_scene_documents','close_scene','open_scene')
    $instructions='Use only the jme MCP server. This is a disposable synthetic editor test. In the active Clients.j3o create exactly one node named NAME, save the scene, close it, reopen Clients.j3o in the same project (obtain project from list_scene_documents before closing), and verify the node using get_scene_tree. Report success only after verification. Do not use shell, files, web, or other tools.'
    $cargoId=(Get-Content "$Run/clients.ready" -Raw)
    if($cargoId -eq 'terrain'){
        $tools=@('get_active_terrain','sculpt_terrain','sample_terrain_heights','save_terrain')
        $instructions='Use only the jme MCP tools. Inspect the active Range.j3o terrain. Use sculpt_terrain with brush level, radius 4, strength 1, precise true, points [COORD], height HEIGHT. Save with save_terrain and verify using sample_terrain_heights at COORD. Do not use any other tools.'
    }elseif($cargoId){
        $tools=@('get_object_properties','set_user_data','save_scene')
        $instructions="Use only jme MCP. In the active observatory repair scene inspect the cargo object with id $cargoId using get_object_properties. Set user data on that object with key NAME, type String and value inspected. Save the scene and verify your entry using get_object_properties. Do not use any other tools."
    }
    $config=@{mcpServers=@{jme=@{type='http';url=$url;headers=@{Authorization='Bearer ${JME_MCP_TOKEN}'}}}}
    $config|ConvertTo-Json -Depth 6 |Set-Content "$($work.FullName)/mcp.json" -Encoding utf8NoBOM
    $enabled='mcp_servers.jme.enabled_tools=['+(($tools|ForEach-Object {'"'+$_+'"'}) -join ',')+']'
    & codex exec --ignore-user-config --ephemeral --skip-git-repo-check -s read-only -c ('mcp_servers.jme.url="'+$url+'"') -c 'mcp_servers.jme.bearer_token_env_var="JME_MCP_TOKEN"' -c $enabled -c 'mcp_servers.jme.default_tools_approval_mode="approve"' ($instructions.Replace('NAME','CodexAcceptance').Replace('COORD','[32,32]').Replace('HEIGHT','11')) *> "$Run/codex-client.log"
    if($LASTEXITCODE){throw "Codex acceptance failed. See $Run/codex-client.log"}
    $allowed=($tools|ForEach-Object {"mcp__jme__$_"}) -join ','
    & claude -p --no-session-persistence --setting-sources '' --strict-mcp-config --mcp-config "$($work.FullName)/mcp.json" --tools '' --permission-mode dontAsk --allowedTools $allowed -- ($instructions.Replace('NAME','ClaudeAcceptance').Replace('COORD','[64,64]').Replace('HEIGHT','17')) *> "$Run/claude-client.log"
    if($LASTEXITCODE){throw "Claude Code acceptance failed. See $Run/claude-client.log"}
    New-Item -ItemType File -Path "$Run/clients.done"|Out-Null
}finally{
    Pop-Location
    $env:JME_MCP_TOKEN=$oldToken
}
