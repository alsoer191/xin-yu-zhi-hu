<#
    install-mysql-continue.ps1 —— 从「ZIP 已下载」继续装 MySQL。

    ── 为什么需要这个续跑脚本 ──
    install-mysql.ps1 第一次执行时，ZIP 下载完（246.8 MB）之后中断了。
    中断原因不在脚本本身：`curl.exe` 的下载进度输出是**用回车刷新的**，
    而通过 SSH 执行时，PowerShell 会把远端 stderr 当作 CLIXML 反序列化 ——
    进度条里的控制字符会让解析直接失败并终止管道。

    所以这个续跑脚本：
      1. 跳过下载（ZIP 已在），从解压开始
      2. 所有调用外部程序的地方都优先用不会产生进度输出的参数
      3. 每步都先判断"是不是已经做过"，可重复执行

    用法：powershell -NoProfile -File install-mysql-continue.ps1
#>

$ErrorActionPreference = 'Stop'

$Base     = 'C:\xinyu'
$MySqlDir = "$Base\mysql"
$DataDir  = "$MySqlDir\data"
$TmpZip   = "$Base\mysql.zip"
$Service  = 'MySQL84'
$Port     = 3306
$RootPwd  = if ($env:MYSQL_ROOT_PASSWORD) { $env:MYSQL_ROOT_PASSWORD } else { 'Xinyu@2026' }

function Step($m) { Write-Host "`n==> $m" }
function Info($m) { Write-Host "    $m" }

Step '1/6  确认 ZIP 已在'
if (-not (Test-Path $TmpZip)) { throw "缺少 $TmpZip，请先跑 install-mysql.ps1 完成下载" }
$mb = [math]::Round((Get-Item $TmpZip).Length / 1MB, 1)
Info "mysql.zip = $mb MB"
if ($mb -lt 100) { throw "ZIP 只有 $mb MB，不像完整的 MySQL 包" }

Step '2/6  解压'
$mysqld = "$MySqlDir\bin\mysqld.exe"
if (Test-Path $mysqld) {
    Info '已解压过，跳过'
} else {
    New-Item -ItemType Directory -Path $MySqlDir -Force | Out-Null
    # tar.exe 比 Expand-Archive 快很多（后者逐文件走 .NET）
    & tar.exe -xf $TmpZip -C $MySqlDir --strip-components=1
    if ($LASTEXITCODE -ne 0) { throw "解压失败（tar 退出码 $LASTEXITCODE）" }
    Info '解压完成'
}
if (-not (Test-Path $mysqld)) { throw "解压后仍找不到 $mysqld" }
Info "mysqld.exe 就位"

Step '3/6  写 my.ini'
New-Item -ItemType Directory -Path "$MySqlDir\logs", "$MySqlDir\tmp" -Force | Out-Null
$myIni = "$MySqlDir\my.ini"
if (Test-Path $myIni) {
    Copy-Item $myIni "$myIni.bak" -Force
    Info '已备份原 my.ini'
}
# 单引号 here-string：避免反斜杠被 PowerShell 当转义符
$ini = @'
[mysqld]
port=3306
bind-address=127.0.0.1
basedir=C:\xinyu\mysql
datadir=C:\xinyu\mysql\data
tmpdir=C:\xinyu\mysql\tmp
character-set-server=utf8mb4
collation-server=utf8mb4_unicode_ci
innodb_buffer_pool_size=256M
performance_schema=OFF
max_connections=50
table_open_cache=200
tmp_table_size=16M
max_heap_table_size=16M
log-error=C:\xinyu\mysql\logs\error.log
slow_query_log=OFF
general_log=OFF
innodb_flush_log_at_trx_commit=1

[client]
port=3306
default-character-set=utf8mb4

[mysql]
default-character-set=utf8mb4
'@
[System.IO.File]::WriteAllText($myIni, $ini, (New-Object System.Text.UTF8Encoding($false)))
Info "已写入 $myIni"

Step '4/6  初始化数据目录'
if (Test-Path "$DataDir\mysql") {
    Info '已初始化过，跳过'
} else {
    # ⚠️ --console 会让 mysqld 把日志写到 stderr。走 SSH 时 stderr 会被
    #    PowerShell 当 CLIXML 解析，容易出现与上面 curl 同类的问题。
    #    所以这里**不加 --console**，让日志走 my.ini 里的 log-error 文件。
    & $mysqld --defaults-file="$myIni" --initialize-insecure
    if ($LASTEXITCODE -ne 0) {
        Info '--- 错误日志尾部 ---'
        if (Test-Path "$MySqlDir\logs\error.log") { Get-Content "$MySqlDir\logs\error.log" -Tail 20 | ForEach-Object { Info $_ } }
        throw "初始化失败（退出码 $LASTEXITCODE）"
    }
    Info '初始化完成（root 暂为空密码）'
}

Step '5/6  安装并启动服务'
$svc = Get-Service -Name $Service -ErrorAction SilentlyContinue
if ($svc) {
    Info "服务已存在（$($svc.Status)）"
} else {
    & $mysqld --install $Service --defaults-file="$myIni"
    if ($LASTEXITCODE -ne 0) { throw "服务安装失败（退出码 $LASTEXITCODE）" }
    Info "已安装服务 $Service"
}
& sc.exe config $Service start= auto | Out-Null
if ((Get-Service $Service).Status -ne 'Running') { Start-Service $Service }
Info "服务状态：$((Get-Service $Service).Status)"

# 等就绪：mysqld 起来到能接受连接有间隔，直接连会误判成安装失败
$mysqlExe = "$MySqlDir\bin\mysql.exe"
$ready = $false
for ($i = 1; $i -le 30; $i++) {
    Start-Sleep -Seconds 2
    & "$MySqlDir\bin\mysqladmin.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root ping *> $null
    if ($LASTEXITCODE -eq 0) { $ready = $true; Info "就绪（第 $($i*2) 秒）"; break }
}
if (-not $ready) {
    if (Test-Path "$MySqlDir\logs\error.log") { Get-Content "$MySqlDir\logs\error.log" -Tail 20 | ForEach-Object { Info $_ } }
    throw 'MySQL 60 秒内未就绪'
}

Step '6/6  设置 root 密码并自检'
# 密码通过环境变量传给 mysql 客户端（MYSQL_PWD），不放在命令行里 ——
# 命令行对同机其他用户可见
$env:MYSQL_PWD = $RootPwd
& $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root -e "SELECT 1;" *> $null
if ($LASTEXITCODE -ne 0) {
    # 空密码状态：设成目标密码
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
    $sql = "ALTER USER 'root'@'localhost' IDENTIFIED BY '$RootPwd'; FLUSH PRIVILEGES;"
    $sqlFile = "$env:TEMP\setpwd.sql"
    [System.IO.File]::WriteAllText($sqlFile, $sql, (New-Object System.Text.UTF8Encoding($false)))
    & $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root -e "source $($sqlFile.Replace('\','/'))" *> $null
    Remove-Item $sqlFile -Force -ErrorAction SilentlyContinue
    $env:MYSQL_PWD = $RootPwd
    Info 'root 密码已设置'
} else {
    Info 'root 密码已是目标值（或此前已设置）'
}

# 防火墙：只放行回环
$ruleName = 'MySQL84 (loopback only)'
if (-not (Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue)) {
    New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP `
        -LocalPort $Port -RemoteAddress 127.0.0.1 -Action Allow | Out-Null
    Info '已添加防火墙规则（仅 127.0.0.1）'
}

Write-Output ''
Write-Output '--- 服务 ---'
Get-Service $Service | Select-Object Name, Status, StartType | Format-Table -AutoSize | Out-String | Write-Output
Write-Output '--- 版本与字符集 ---'
& $mysqlExe --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e "SELECT VERSION(), @@character_set_server, @@collation_server;" | Write-Output
Write-Output '--- 端口监听（应只有 127.0.0.1）---'
Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
    Select-Object LocalAddress, LocalPort | Format-Table -AutoSize | Out-String | Write-Output
Write-Output '--- 内存占用 ---'
Get-Process mysqld -ErrorAction SilentlyContinue | ForEach-Object { Write-Output ("{0:N0} MB" -f ($_.WorkingSet64/1MB)) }

Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
Write-Output ''
Write-Output 'DONE. 下一步：init-database.ps1'
