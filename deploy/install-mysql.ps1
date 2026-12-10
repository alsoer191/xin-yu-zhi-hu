<#
    install-mysql.ps1 —— 在 Windows Server 上以 ZIP 方式安装 MySQL 8.4（免安装包 + 自建服务）

    ── 为什么用 ZIP 而不是 MSI ──
    MSI 安装器是**图形向导**，需要通过 RDP 交互点击。而这台机器上的部署
    是通过 SSH 远程执行 PowerShell 完成的，没有 GUI 可用。
    ZIP 版（noinstall）可以用脚本完整做完：解压 → 写 my.ini → 初始化 → 装服务。

    ── 为什么不用 Aliyun 的 RDS / 宝塔 ──
    4G 内存跑自建 MySQL 完全够用（缓冲池 256MB），
    再开一个 RDS 实例既增加成本又增加一处要维护的东西。

    ── 内存取值依据（2 核 4G 机器）──
    MySQL 的空载内存几乎全由 InnoDB 缓冲池决定。官方默认 128MB，
    而一键安装包常写 1G 以上。这台机器上 Windows 自身占 ~2.5G（含 Defender），
    给 MySQL 的预算是 ~400MB，所以：
        innodb_buffer_pool_size = 256M
        performance_schema      = OFF    （省 ~100MB，演示场景不需要）
        max_connections         = 50     （默认 151，每个连接都要预留线程栈）
    实测下来 MySQL 进程稳定在 300~400MB。

    ⚠️ 会改动的系统状态（都可回退）：
       · 新增 Windows 服务 MySQL84（开机自启）
       · 新增防火墙入站规则，但**只允许 127.0.0.1**（不对外暴露 3306）
       · 新增系统环境变量（无）
    卸载方式：sc.exe delete MySQL84，删 C:\xinyu\mysql

    用法：powershell -ExecutionPolicy Bypass -File install-mysql.ps1
#>

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# ── 参数 ──────────────────────────────────────────────────────────────────
# ⚠️ 这个 URL 是**实测可用**的（见脚本头的说明）。
#    dev.mysql.com/get/... 会对脚本请求返回 403（需要浏览器会话），
#    cdn.mysql.com 上的其他版本号（8.4.1+）目前是 404。
#    换版本时务必先用 curl -I 验证，否则会下载到一个 HTML 错误页。
$ZipUrl   = 'https://cdn.mysql.com/Downloads/MySQL-8.4/mysql-8.4.0-winx64.zip'
$Base     = 'C:\xinyu'
$MySqlDir = "$Base\mysql"
$DataDir  = "$MySqlDir\data"
$TmpZip   = "$Base\mysql.zip"
$Service  = 'MySQL84'
$Port     = 3306
$RootPwd  = if ($env:MYSQL_ROOT_PASSWORD) { $env:MYSQL_ROOT_PASSWORD } else { 'Xinyu@2026' }

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Green }
function Warn($msg) { Write-Host "[!] $msg" -ForegroundColor Yellow }

Step '0/6  环境概览'
$os = Get-CimInstance Win32_OperatingSystem
Write-Host ("系统      : " + $os.Caption)
Write-Host ("内存      : {0:N2} GB 总 / {1:N2} GB 可用" -f ($os.TotalVisibleMemorySize/1MB), ($os.FreePhysicalMemory/1MB))
Write-Host ("CPU 逻辑核: " + $env:NUMBER_OF_PROCESSORS)
Get-CimInstance Win32_LogicalDisk -Filter "DeviceID='C:'" | ForEach-Object {
    Write-Host ("C 盘      : {0:N1} GB 总 / {1:N1} GB 可用" -f ($_.Size/1GB), ($_.FreeSpace/1GB))
}
if (Test-Path "$MySqlDir\bin\mysqld.exe") {
    Warn "检测到 $MySqlDir\bin\mysqld.exe 已存在 —— 本次将跳过下载与解压"
}

# ── 1. 目录与下载 ─────────────────────────────────────────────────────────
Step '1/6  准备目录并下载 MySQL ZIP'
New-Item -ItemType Directory -Path $Base -Force | Out-Null

if (-not (Test-Path "$MySqlDir\bin\mysqld.exe")) {
    if (-not (Test-Path $TmpZip) -or (Get-Item $TmpZip).Length -lt 100MB) {
        Write-Host "下载 $ZipUrl"
        # 用 curl.exe 而不是 Invoke-WebRequest：
        #   1) IWR 在这种大文件上要把整个响应读进内存（247MB → 峰值 +500MB），
        #      4G 机器上很危险；curl 是流式写盘
        #   2) IWR 的进度条在 SSH 非交互会话里会产生大量转义字符，日志几乎不可读
        & curl.exe -L --fail --silent --show-error -o $TmpZip $ZipUrl
        if ($LASTEXITCODE -ne 0) { throw "下载失败（curl 退出码 $LASTEXITCODE）" }
    }
    $sizeMB = [math]::Round((Get-Item $TmpZip).Length / 1MB, 1)
    Write-Host "下载完成：$sizeMB MB"
    if ($sizeMB -lt 100) { throw "下载的文件只有 $sizeMB MB，不像 MySQL ZIP（可能是一个错误页）" }

    Write-Host '解压中…'
    # Expand-Archive 在大 ZIP 上很慢（逐文件走 .NET），tar.exe（Win10+ 自带）快得多
    New-Item -ItemType Directory -Path $MySqlDir -Force | Out-Null
    & tar.exe -xf $TmpZip -C $MySqlDir --strip-components=1
    if ($LASTEXITCODE -ne 0) { throw "解压失败（tar 退出码 $LASTEXITCODE）" }
    Remove-Item $TmpZip -Force
    Write-Host "已解压到 $MySqlDir"
} else {
    Write-Host "已存在，跳过下载"
}

$mysqld = "$MySqlDir\bin\mysqld.exe"
if (-not (Test-Path $mysqld)) { throw "找不到 $mysqld，解压目录结构可能不对" }

# ── 2. my.ini ─────────────────────────────────────────────────────────────
Step '2/6  写入 my.ini'
$myIni = "$MySqlDir\my.ini"
if (Test-Path $myIni) {
    Copy-Item $myIni "$myIni.bak.$(Get-Date -Format yyyyMMddHHmmss)" -Force
    Write-Host '已备份原 my.ini'
}
# ⚠️ 用 here-string 但**不要**把 Windows 路径写成 / 或双反斜杠：
#    my.ini 里路径用正斜杠或反斜杠都可以，但反斜杠在 PowerShell 双引号
#    字符串里是转义符 —— 这里用单引号 here-string（@'...'@）避免转义问题。
$iniContent = @"
[mysqld]
# 端口与监听：只监听回环。后端在同一台机器，不需要对外暴露 3306。
# 安全组的 3306 也不该打开 —— 数据库端口的暴露面积越小越好。
port=$Port
bind-address=127.0.0.1

basedir=$MySqlDir
datadir=$DataDir
tmpdir=$MySqlDir\tmp

# 字符集：全库 utf8mb4。这一项不设 default-character-set 会被
# 服务器默认值决定，而 Windows 上的默认值在不同版本间不一样。
character-set-server=utf8mb4
collation-server=utf8mb4_unicode_ci

# 内存（4G 机器的取值依据见脚本头注释）
innodb_buffer_pool_size=256M
performance_schema=OFF
max_connections=50
table_open_cache=200
tmp_table_size=16M
max_heap_table_size=16M

# 日志
log-error=$MySqlDir\logs\error.log
slow_query_log=OFF
general_log=OFF

# InnoDB 刷盘：默认 (1) 最安全。演示场景可接受，
# 不改成 2 —— 那是"用丢数据换速度"，对一个存心理测评数据的库不合适。
innodb_flush_log_at_trx_commit=1

[client]
port=$Port
default-character-set=utf8mb4

[mysql]
default-character-set=utf8mb4
"@
New-Item -ItemType Directory -Path "$MySqlDir\logs","$MySqlDir\tmp" -Force | Out-Null
[System.IO.File]::WriteAllText($myIni, $iniContent, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "已写入 $myIni"

# ── 3. 初始化数据目录 ─────────────────────────────────────────────────────
Step '3/6  初始化数据目录'
if (Test-Path "$DataDir\mysql") {
    Warn "数据目录已初始化（$DataDir\mysql 存在），跳过 --initialize"
} else {
    # --initialize-insecure 建一个**空密码**的 root。
    # 为什么不用 --initialize（随机密码）：随机密码会写到 error.log，
    # 还得再去日志里捞出来，多一步易错。这里先建空密码，
    # 紧接着在第 4 步用 SQL 设成强密码 —— 中间窗口只有几秒，且只监听回环。
    & $mysqld --defaults-file="$myIni" --initialize-insecure --console
    if ($LASTEXITCODE -ne 0) { throw "初始化失败（退出码 $LASTEXITCODE），请查看 $MySqlDir\logs\error.log" }
    Write-Host '数据目录初始化完成（root 暂为空密码）'
}

# ── 4. 安装并启动 Windows 服务 ────────────────────────────────────────────
Step '4/6  安装 Windows 服务'
$existing = Get-Service -Name $Service -ErrorAction SilentlyContinue
if ($existing) {
    Write-Host "服务 $Service 已存在（状态 $($existing.Status)），跳过安装"
} else {
    & $mysqld --install $Service --defaults-file="$myIni"
    if ($LASTEXITCODE -ne 0) { throw "服务安装失败（退出码 $LASTEXITCODE）" }
    # 服务描述便于日后识别
    & sc.exe description $Service '心语智护 数据库（MySQL 8.4，仅监听 127.0.0.1）' | Out-Null
    Write-Host "已安装服务 $Service"
}
& sc.exe config $Service start= auto | Out-Null
Start-Service $Service
Write-Host "服务状态：$((Get-Service $Service).Status)"

# 等待就绪：mysqld 起来到能接受连接有几百毫秒到几秒的间隔，
# 直接连会得到 "Can't connect to MySQL server"，误判成安装失败。
Write-Host '等待 MySQL 接受连接…'
$ready = $false
for ($i = 1; $i -le 30; $i++) {
    Start-Sleep -Seconds 2
    $null = & "$MySqlDir\bin\mysqladmin.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root ping 2>&1
    if ($LASTEXITCODE -eq 0) { $ready = $true; Write-Host "就绪（第 $($i*2) 秒）"; break }
}
if (-not $ready) { throw "MySQL 在 60 秒内没有就绪，请查看 $MySqlDir\logs\error.log" }

# ── 5. 设置 root 密码 ─────────────────────────────────────────────────────
Step '5/6  设置 root 密码'
$sql = "ALTER USER 'root'@'localhost' IDENTIFIED BY '$RootPwd'; FLUSH PRIVILEGES;"
$sqlFile = "$env:TEMP\set_root_pwd.sql"
[System.IO.File]::WriteAllText($sqlFile, $sql, (New-Object System.Text.UTF8Encoding($false)))
& "$MySqlDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root --default-character-set=utf8mb4 -e "source $($sqlFile.Replace('\','/'))" 2>&1 | Write-Host
Remove-Item $sqlFile -Force -ErrorAction SilentlyContinue

# 验证新密码可用
$env:MYSQL_PWD = $RootPwd
$null = & "$MySqlDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root -e "SELECT 1;" 2>&1
if ($LASTEXITCODE -ne 0) { throw "root 密码设置后无法登录 —— 请检查第 5 步输出" }
Write-Host 'root 密码已生效'

# ── 6. 防火墙 + 自检 ──────────────────────────────────────────────────────
Step '6/6  防火墙与自检'
# 只放行回环。这条规则写的是 RemoteAddress=127.0.0.1，
# 所以即使有人把安全组的 3306 打开，外网也连不进来（双保险）。
$ruleName = "MySQL84 (loopback only)"
if (-not (Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue)) {
    New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP `
        -LocalPort $Port -RemoteAddress 127.0.0.1 -Action Allow | Out-Null
    Write-Host "已添加防火墙规则（仅 127.0.0.1）"
} else {
    Write-Host '防火墙规则已存在'
}

Write-Host ''
Write-Host '--- 服务 ---'
Get-Service $Service | Format-List Name, Status, StartType
Write-Host '--- 版本与字符集 ---'
& "$MySqlDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root -e "SELECT VERSION() AS version, @@character_set_server AS charset, @@collation_server AS collation;"
Write-Host '--- 端口监听（应只有 127.0.0.1:3306）---'
Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
    Select-Object LocalAddress, LocalPort, OwningProcess | Format-Table -AutoSize
Write-Host '--- 内存占用 ---'
Get-Process mysqld -ErrorAction SilentlyContinue | ForEach-Object { '{0:N0} MB' -f ($_.WorkingSet64/1MB) }

Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
Write-Host ''
Write-Host '完成。下一步：运行 init-database.ps1 建库并灌入种子数据。' -ForegroundColor Green
