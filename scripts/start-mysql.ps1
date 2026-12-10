# ============================================================================
#  start-mysql.ps1 —— 启动本机开发用 MySQL（端口 3306）
#
#  用法（普通权限即可）：
#      powershell -ExecutionPolicy Bypass -File scripts\start-mysql.ps1
#  重新启动（先停再起）：
#      powershell -ExecutionPolicy Bypass -File scripts\start-mysql.ps1 -Restart
#
#  ⚠️ 命令是 `powershell`（Windows PowerShell 5.1），不是 `pwsh`。
#     本机没装 PowerShell 7，写 `pwsh -File` 会报"无法将 pwsh 识别为 cmdlet"。
#
#  ── 优先走 Windows 服务 ──
#  本脚本按这个顺序尝试：
#    ① 服务 XinyuMySQL 已注册  → Start-Service 启动（最可靠，与终端无关）
#    ② 服务未注册              → 提示用管理员跑 register-mysql-service.ps1
#
#  ⚠️ 为什么不在这里"直接启动 mysqld 进程" ──
#  实测过：`Start-Process -WindowStyle Hidden` 启动的 mysqld **不能脱离父进程**。
#  在某个终端/会话里启动它，那个会话结束（关窗口、任务结束）时 mysqld 会被一起收走，
#  表现为"刚才还能连数据库，过一会儿就报 10061 连不上" —— 很难归因。
#  所以本脚本**刻意不做**这种启动方式：宁可不启动、让你去装服务，
#  也不给一个"看起来启动了、其实随时会没"的假象。
# ============================================================================

param(
    [switch]$Restart
)

$ErrorActionPreference = 'Stop'

$BinDir  = 'D:\MySQL_shixun\mysql-8.0.36-winx64'
$DataDir = 'D:\workspace\xinyu-mysql\data'
$LogDir  = 'D:\workspace\xinyu-mysql'
$Service = 'XinyuMySQL'
$Port    = 3306

function Test-DbReady {
    $env:MYSQL_PWD = '123456'
    & "$BinDir\bin\mysqladmin.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root ping *> $null
    $ok = ($LASTEXITCODE -eq 0)
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue
    return $ok
}

function Show-Summary {
    $env:MYSQL_PWD = '123456'
    $ver = (& "$BinDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e "SELECT VERSION();" 2>&1) -join ''
    $tbl = (& "$BinDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='db_xinyu_zhi_hu';" 2>&1) -join ''
    $usr = (& "$BinDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e "SELECT COUNT(*) FROM db_xinyu_zhi_hu.sys_user;" 2>&1) -join ''
    $cri = (& "$BinDir\bin\mysql.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root -N -e "SELECT COUNT(*) FROM db_xinyu_zhi_hu.warning_record WHERE risk_level='CRISIS' AND status='pending';" 2>&1) -join ''
    Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue

    Write-Host ""
    Write-Host "MySQL 已就绪" -ForegroundColor Green
    Write-Host "  版本       : $ver"
    Write-Host "  端口       : $Port"
    Write-Host "  账号       : root / 123456"
    Write-Host "  业务库     : db_xinyu_zhi_hu（$tbl 张表）"
    Write-Host "  账号总数   : $usr"
    Write-Host "  待处理危机 : $cri（值班通道据此显示）"
    Write-Host ""
    Write-Host "接下来：" -ForegroundColor Cyan
    Write-Host "  后端: cd D:\springBoot\xinyu-zhi-hu-backend ; .\mvnw.cmd spring-boot:run"
    Write-Host "  前端: cd D:\vue3_first\xin-yu-zhi-hu        ; npm run dev"
    Write-Host "  打开: http://localhost:5173"
}

# ── 服务是否已注册 ──────────────────────────────────────────────────────────
$svc = Get-Service $Service -ErrorAction SilentlyContinue

if (-not $svc) {
    Write-Host "[!] 服务 $Service 尚未注册。" -ForegroundColor Yellow
    Write-Host ""
    Write-Host "请用**管理员**权限运行一次（只需一次）：" -ForegroundColor Cyan
    Write-Host "    powershell -ExecutionPolicy Bypass -File scripts\register-mysql-service.ps1"
    Write-Host ""
    Write-Host "装好之后，本脚本与 stop-mysql.ps1 就能正常使用，" -ForegroundColor Gray
    Write-Host "并且 MySQL 会开机自启、不随终端退出而中断。" -ForegroundColor Gray
    Write-Host ""

    # 已有手工实例还在跑时提示一下，别让人以为完全没有数据库
    if (Test-DbReady) {
        Write-Host "（检测到 3306 上已有 MySQL 在运行 —— 可能是之前手工启动的。" -ForegroundColor Gray
        Write-Host "  它能用，但生命周期不受服务管理器保证，建议尽快注册成服务。）" -ForegroundColor Gray
        Show-Summary
        exit 0
    }
    exit 1
}

# ── 已在运行 / 启动 / 重启 ──────────────────────────────────────────────────
if ($svc.Status -eq 'Running') {
    if (-not $Restart) {
        Write-Host "MySQL 服务已在运行，无需重复启动（要重启请加 -Restart）。" -ForegroundColor Green
        Show-Summary
        exit 0
    }
    Write-Host "按 -Restart 要求重启服务…" -ForegroundColor Cyan
    Restart-Service $Service -Force
} else {
    Write-Host "启动 MySQL 服务（端口 $Port）…" -ForegroundColor Cyan
    Start-Service $Service
}

# ── 等就绪（mysqld 从启动到能接受连接有间隔，直接连会误判成失败）──────────
$ready = $false
for ($i = 1; $i -le 30; $i++) {
    Start-Sleep -Seconds 1
    if (Test-DbReady) { $ready = $true; break }
}
if (-not $ready) {
    Write-Host "[x] 30 秒内未就绪。错误日志尾部：" -ForegroundColor Red
    Get-Content "$LogDir\server.err" -Tail 20 -ErrorAction SilentlyContinue | ForEach-Object { Write-Host "    $_" }
    exit 1
}

Show-Summary
