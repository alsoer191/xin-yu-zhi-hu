<#
    install-jre.ps1 —— 安装 Java 运行环境（Microsoft Build of OpenJDK 17）

    ── 为什么用 Microsoft 的 OpenJDK，而不是 Oracle JDK ──
    ① 许可：Oracle JDK 从 17 起是 NFTC 许可，**生产使用需要付费**。
       这是教学/竞赛项目，用 Oracle JDK 属于许可风险，而 OpenJDK 构建是 GPLv2+CE，无此问题。
    ② 可下载性：Oracle 的下载页对脚本请求返回 403（要浏览器会话），
       本项目部署 MySQL 时已经因为同类问题浪费过时间。
       Microsoft 的构建托管在 download.visualstudio.microsoft.com，直链可用（实测 HTTP 200）。
    ③ 与本项目匹配：Spring Boot 3.5 要求 Java 17+，Microsoft Build 17.0.20.1 完全满足。

    ⚠️ 为什么下载完整 JDK（178MB）而不是 JRE（约 45MB）：
       Oracle/OpenJDK 从 11 起**不再单独发 JRE**了（jlink 生成的裁剪镜像除外）。
       网上那些"jre-17-windows-x64.zip"多是第三方重新打包的，来源不可控 ——
       部署一个存心理测评数据的系统，不该从非官方渠道取运行时。
       178MB 对 4G 机器不算负担，解压后约 300MB，C 盘有 24GB 可用。

    用法：powershell -NoProfile -File C:\xinyu\deploy\install-jre.ps1
#>

$ErrorActionPreference = 'Stop'

$Base    = 'C:\xinyu'
$JdkDir  = "$Base\jdk"
$TmpZip  = "$Base\jdk.zip"
$LogFile = "$Base\logs\install-jre.log"
$Url     = 'https://aka.ms/download-jdk/microsoft-jdk-17-windows-x64.zip'

New-Item -ItemType Directory -Path "$Base\logs" -Force | Out-Null
function W([string]$m) { Write-Output $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }

W "=== 安装 JDK 17 $(Get-Date -Format 'HH:mm:ss') ==="

if (Test-Path "$JdkDir\bin\java.exe") {
    W "已存在 $JdkDir\bin\java.exe，跳过下载解压"
} else {
    W "下载 $Url"
    # curl 静默下载：进度条的输出会破坏 SSH 下的 CLIXML 解析（curl/tar 已踩过两次）
    if (-not (Test-Path $TmpZip) -or (Get-Item $TmpZip).Length -lt 100MB) {
        & curl.exe -L --fail --silent --show-error -o $TmpZip $Url
        if ($LASTEXITCODE -ne 0) { throw "下载失败（curl 退出码 $LASTEXITCODE）" }
    }
    $mb = [math]::Round((Get-Item $TmpZip).Length / 1MB, 1)
    W "下载完成 $mb MB"
    if ($mb -lt 100) { throw "文件只有 $mb MB，不像完整 JDK 包" }

    W '解压中…'
    New-Item -ItemType Directory -Path $JdkDir -Force | Out-Null
    # tar.exe 比 Expand-Archive 快很多（后者逐文件走 .NET）
    & tar.exe -xf $TmpZip -C $JdkDir --strip-components=1
    # ⚠️ tar 在"目标文件已存在"时会返回非 0，但解压本身可能是成功的
    #    （MySQL ZIP 那次就是这样误判成失败的）。所以这里不看返回码，
    #    直接检查关键文件是否存在。
    if (-not (Test-Path "$JdkDir\bin\java.exe")) {
        throw "解压后找不到 java.exe（tar 退出码 $LASTEXITCODE）"
    }
    Remove-Item $TmpZip -Force -ErrorAction SilentlyContinue
    W '解压完成'
}

# ── 环境变量 ────────────────────────────────────────────────────────────────
# 用**机器级**环境变量：后端要以 Windows 服务身份运行，
# 而服务运行在 SYSTEM 账户下，读不到某个用户的用户级变量。
# 只设用户级会导致"命令行能跑、服务起不来"这种难查的问题。
W '设置机器级环境变量 JAVA_HOME / PATH'
[Environment]::SetEnvironmentVariable('JAVA_HOME', $JdkDir, 'Machine')
$machinePath = [Environment]::GetEnvironmentVariable('Path', 'Machine')
if ($machinePath -notlike "*$JdkDir\bin*") {
    [Environment]::SetEnvironmentVariable('Path', "$machinePath;$JdkDir\bin", 'Machine')
    W "已把 $JdkDir\bin 加入机器级 PATH"
} else {
    W 'PATH 已包含，跳过'
}

# ── 自检 ────────────────────────────────────────────────────────────────────
W ''
W '--- 版本 ---'
$ver = & "$JdkDir\bin\java.exe" -version 2>&1
$ver | ForEach-Object { W ("  " + $_) }
W ("java.exe 退出码 = " + $LASTEXITCODE)

W ''
W '--- 关键可执行文件 ---'
foreach ($e in @('java.exe', 'javaw.exe', 'jps.exe')) {
    W ("  $e : " + (Test-Path "$JdkDir\bin\$e"))
}
W ("JAVA_HOME(机器级) = " + [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine'))

# 进程级刷新，便于后续脚本同会话使用
$env:JAVA_HOME = $JdkDir
$env:Path = "$env:Path;$JdkDir\bin"

W ''
W 'RESULT: OK'
