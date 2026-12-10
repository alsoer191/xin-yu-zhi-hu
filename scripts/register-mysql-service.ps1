# ============================================================================
#  register-mysql-service.ps1 —— 把本机开发用 MySQL 注册成 Windows 服务
#
#  ⚠️⚠️ 必须以**管理员身份**运行（注册服务需要写 SCM，普通权限会报
#        [SC] OpenSCManager FAILED 5: Access is denied）。
#
#  用法（右键「Windows PowerShell」→ 以管理员身份运行）：
#      cd D:\springBoot\xinyu-zhi-hu-backend
#      powershell -ExecutionPolicy Bypass -File scripts\register-mysql-service.ps1
#
#  ── 为什么必须装成服务 ──
#  这不是"更规范"的问题，是"能不能用"的问题。实测过三种启动方式：
#
#    ① 在脚本里直接 & mysqld          → 脚本一退出，mysqld 跟着结束
#    ② Start-Process -WindowStyle Hidden → 同样**不能**脱离父进程。
#       我在会话里这样启动的 mysqld，会话结束时进程就被收走了，
#       表现为"刚才还能连、过一会儿就连不上（错误 10061）"
#    ③ 注册成 Windows 服务            → 由服务管理器持有，与本终端无关；
#       还能设为开机自启，重启电脑后不用手动拉起来
#
#  另外服务方式还带来两个好处：
#    · 关闭终端/重启电脑都不影响数据库
#    · `Get-Service XinyuMySQL` / `Restart-Service` 就能管理，不用记命令行
#
#  ── 注册的参数 ──
#    程序目录 : D:\MySQL_shixun\mysql-8.0.36-winx64
#    数据目录 : D:\workspace\xinyu-mysql\data（本项目专用，与你原有的
#               D:\MySQL_shixun\mysql-8.0.36-winx64\data 分开）
#    端口     : 3306，账号 root / 123456
#    服务名   : XinyuMySQL（与 wamp 的 wampmysqld 区分开，不会互相干扰）
# ============================================================================

$ErrorActionPreference = 'Stop'

# ── 管理员检查 ──────────────────────────────────────────────────────────────
$isAdmin = ([Security.Principal.WindowsPrincipal] [Security.Principal.WindowsIdentity]::GetCurrent()
           ).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
if (-not $isAdmin) {
    Write-Host "[x] 需要管理员权限。" -ForegroundColor Red
    Write-Host "    请右键「Windows PowerShell」→ 以管理员身份运行，然后重跑本脚本。"
    exit 1
}

$BinDir  = 'D:\MySQL_shixun\mysql-8.0.36-winx64'
$DataDir = 'D:\workspace\xinyu-mysql\data'
$LogDir  = 'D:\workspace\xinyu-mysql'
$Service = 'XinyuMySQL'
$Port    = 3306

Write-Host "== 1/5  前置检查 ==" -ForegroundColor Cyan
if (-not (Test-Path "$BinDir\bin\mysqld.exe")) { throw "找不到 $BinDir\bin\mysqld.exe" }
if (-not (Test-Path "$DataDir\mysql")) { throw "数据目录未初始化：$DataDir（请先 --initialize-insecure）" }
New-Item -ItemType Directory -Path $LogDir -Force | Out-Null
Write-Host "  程序: $BinDir"
Write-Host "  数据: $DataDir"

Write-Host ""
Write-Host "== 2/5  停掉可能占用 3306 的进程 ==" -ForegroundColor Cyan
# 服务注册前先把手工启动的实例停掉，否则服务起来会因端口被占而失败。
Get-Process mysqld -ErrorAction SilentlyContinue | ForEach-Object {
    $cmd = (Get-CimInstance Win32_Process -Filter "ProcessId=$($_.Id)").CommandLine
    if ($cmd -like "*xinyu-mysql*") {
        Write-Host "  优雅停止手工实例 PID $($_.Id)"
        $env:MYSQL_PWD = '123456'
        & "$BinDir\bin\mysqladmin.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root shutdown 2>&1 | Out-Null
        Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
    } else {
        Write-Host "  [跳过] PID $($_.Id) 不是本项目实例（命令行不含 xinyu-mysql）" -ForegroundColor Yellow
    }
}
Start-Sleep -Seconds 5

Write-Host ""
Write-Host "== 3/5  注册服务 $Service ==" -ForegroundColor Cyan
if (Get-Service $Service -ErrorAction SilentlyContinue) {
    Write-Host "  已存在，先删除再重建"
    Stop-Service $Service -Force -ErrorAction SilentlyContinue
    # ⚠️ sc delete 是异步的，立即 create 常报"服务已标记为删除"。
    #    循环等待它真正消失。
    & sc.exe delete $Service | Out-Null
    for ($i = 0; $i -lt 15; $i++) {
        Start-Sleep -Seconds 1
        if (-not (Get-Service $Service -ErrorAction SilentlyContinue)) { break }
    }
}

$binPath = "`"$BinDir\bin\mysqld.exe`" " +
           "--datadir=$($DataDir.Replace('\','/')) " +
           "--port=$Port --mysqlx=OFF " +
           "--log-error=$($LogDir.Replace('\','/'))/server.err " +
           "--character-set-server=utf8mb4 --collation-server=utf8mb4_unicode_ci"

& sc.exe create $Service binPath= $binPath start= auto DisplayName= "心语智护 本机 MySQL ($Port)"
if ($LASTEXITCODE -ne 0) { throw "sc create 失败（退出码 $LASTEXITCODE）" }
& sc.exe description $Service "心语智护项目本机开发数据库（MySQL 8.0.36）数据目录 $DataDir" | Out-Null
# 崩溃自动重启：5s / 10s / 30s
& sc.exe failure $Service reset= 86400 actions= restart/5000/restart/10000/restart/30000 | Out-Null
Write-Host "  已注册（开机自启 + 崩溃自动重启）"

Write-Host ""
Write-Host "== 4/5  启动并等待就绪 ==" -ForegroundColor Cyan
Start-Service $Service
$env:MYSQL_PWD = '123456'
$ready = $false
for ($i = 1; $i -le 30; $i++) {
    Start-Sleep -Seconds 1
    & "$BinDir\bin\mysqladmin.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root ping *> $null
    if ($LASTEXITCODE -eq 0) { $ready = $true; break }
}
Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
if (-not $ready) {
    Write-Host "[x] 服务已安装但 30 秒内未就绪。日志尾部：" -ForegroundColor Red
    Get-Content "$LogDir\server.err" -Tail 20 -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "    $_" }
    exit 1
}

Write-Host ""
Write-Host "== 5/5  自检 ==" -ForegroundColor Cyan
$env:MYSQL_PWD = '123456'
$info = (& "$BinDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root -N `
         -e "SELECT CONCAT(VERSION(),' | 表数=', (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='db_xinyu_zhi_hu'));" 2>&1) -join ''
Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue

Get-Service $Service | Format-Table Name, Status, StartType -AutoSize | Out-String | Write-Host
Write-Host "  数据库: $info"
Write-Host ""
Write-Host "完成。以后管理数据库只用这两条：" -ForegroundColor Green
Write-Host "  启动/重启: Start-Service XinyuMySQL   /   Restart-Service XinyuMySQL"
Write-Host "  停止      : Stop-Service XinyuMySQL"
Write-Host ""
Write-Host "开机自启已开启，重启电脑后无需手动操作。" -ForegroundColor Green
