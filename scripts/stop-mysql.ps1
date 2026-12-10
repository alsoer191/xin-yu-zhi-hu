# ============================================================================
#  stop-mysql.ps1 —— 停止本机开发用的 MySQL（端口 3306）
#
#  用法：pwsh -File scripts\stop-mysql.ps1
#
#  ⚠️ 用 mysqladmin shutdown 优雅关闭，不用 Stop-Process。
#     强杀 mysqld 会跳过 InnoDB 的刷盘与崩溃恢复标记：
#       · 下次启动要做崩溃恢复（启动变慢，日志里一堆 "Recovering"）
#       · 极端情况下丢最后一次已提交的事务
#     开发机上"随手关掉"如果用强杀，日积月累会出现
#     "昨天写的数据今天不见了"这类无法解释的问题。
#
#  ⚠️ 只关 3306 这一个实例。3307 那个验证实例（如果还在跑）不受影响 ——
#     本脚本按端口定位进程，且有进程名校验，不会误杀别的 mysqld。
# ============================================================================

$ErrorActionPreference = 'Stop'

$BinDir = 'D:\MySQL_shixun\mysql-8.0.36-winx64'
$Port   = 3306

$listening = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
if (-not $listening) {
    Write-Host "端口 $Port 上没有 MySQL 在运行，无需停止。" -ForegroundColor Green
    exit 0
}

$proc = Get-Process -Id $listening.OwningProcess -ErrorAction SilentlyContinue
if (-not $proc -or $proc.ProcessName -ne 'mysqld') {
    Write-Host "[x] 端口 $Port 被 $($proc.ProcessName) 占用，不是 mysqld —— 本脚本不动它。" -ForegroundColor Red
    exit 1
}

Write-Host "正在优雅关闭 MySQL（端口 $Port，PID $($proc.Id)）…" -ForegroundColor Cyan

$env:MYSQL_PWD = '123456'
& "$BinDir\bin\mysqladmin.exe" --protocol=tcp -h 127.0.0.1 -P $Port -u root shutdown 2>&1 | Out-Null
$code = $LASTEXITCODE
Remove-Item Env:\MYSQL_PWD -ErrorAction SilentlyContinue

# 等待端口释放
$stopped = $false
for ($i = 1; $i -le 20; $i++) {
    Start-Sleep -Seconds 1
    if (-not (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue)) {
        $stopped = $true
        Write-Host "已停止（用时 $i 秒）" -ForegroundColor Green
        break
    }
}

if (-not $stopped) {
    Write-Host "[!] mysqladmin shutdown 未生效（退出码 $code），改用强制结束。" -ForegroundColor Yellow
    Write-Host "    这可能有未刷盘的数据；正常情况下不应走到这里 ——"
    Write-Host "    常见原因是密码不对（本脚本假定 root/123456），请检查。"
    Stop-Process -Id $proc.Id -Force
    Write-Host "已强制结束 PID $($proc.Id)" -ForegroundColor Yellow
}
