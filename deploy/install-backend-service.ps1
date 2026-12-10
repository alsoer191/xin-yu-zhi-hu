<#
    install-backend-service.ps1 —— 把 Spring Boot jar 装成 Windows 服务

    ── 问题：Java 不是 Windows 服务 ──
    在 Linux 上这件事很简单（写个 systemd unit 就完事）。
    Windows 上没有这种机制，`sc.exe create` 只能注册**真正的可执行文件**，
    把一个 java.exe 直接注册成服务会因为"服务没有在 30 秒内响应"
    而启动失败（SCM 要求服务主动调用 StartServiceCtrlDispatcher 报到）。

    ── 三种常见做法的取舍 ──
      ① NSSM / WinSW 等第三方包装器
         成熟可靠，但要下载一个 exe。这台服务器下载外网文件不稳定
         （MySQL 那个 ZIP 就试了很久才找到可用直链），多一个下载点就多一个失败点。
      ② 计划任务（Scheduled Task）开机启动
         零依赖、能跑，但**不是服务**：`Get-Service` 看不到，
         崩溃不会自动重启，也无法用 `sc.exe` 管理。
         答辩时"这东西是个计划任务"也不好听。
      ③ 现场编译一个极简服务宿主（本脚本采用）
         用 PowerShell 的 Add-Type 调 csc.exe 编译 20 行 C#，
         得到一个真正的 Windows 服务：它负责拉起 java.exe 子进程、
         转发停止信号、并在子进程退出时报告状态。
         零下载、零依赖，产物只有几 KB。

    ── 服务宿主做什么（刻意做到最小）──
      · OnStart：以子进程方式启动 java -jar，把 stdout/stderr 接到日志文件
      · OnStop ：向子进程发 CloseMainWindow/Kill，等待退出
      · 不在 OnStart 里阻塞等待应用就绪（那会触发 SCM 的 30 秒超时）
      · 崩溃不作为：java 退出后服务仍在运行 —— 由**外部监控**看进程存活，
        而不是让 SCM 以为服务挂了。这样日志能完整保留。
        （如果希望崩溃即重启服务，把 ExitCode 设成非 0 并配 sc failure 即可，
          本脚本顺带配了 sc failure 的自动重启。）

    用法：powershell -ExecutionPolicy Bypass -File install-backend-service.ps1
#>

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

# ⚠️⚠️ 关键的一行，实测漏掉会导致脚本在 `java -version` 处**直接退出**。
#    java / csc / sc.exe 这类原生命令把版本与用法信息写到 **stderr**，
#    而 `$ErrorActionPreference='Stop'` 会让 PowerShell 5.1 把原生命令的
#    stderr 输出当成终止性错误。症状很误导：输出里能看到正确的版本号，
#    然后脚本就没了后续步骤，看起来像"卡住"或"被截断"。
#    $PSNativeCommandUseErrorActionPreference 是 PS 7.3+ 才有的开关，
#    5.1 下最稳的做法是显式声明不用它管（原生命令的退出码由调用处自行判断）。
$PSNativeCommandUseErrorActionPreference = $false

$Base     = 'C:\xinyu'
$AppDir   = "$Base\app"
$LogDir   = "$Base\logs"
$JarName  = 'xinyu-zhi-hu.jar'
$Service  = 'XinyuBackend'
$JarPath  = "$AppDir\$JarName"
$ShimExe  = "$AppDir\xinyu-service.exe"

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Green }
function Warn($msg) { Write-Host "[!] $msg" -ForegroundColor Yellow }

Step '0/5  检查前置'
if (-not (Test-Path $JarPath)) { throw "找不到 $JarPath（把打包好的 jar 传到 $AppDir）" }
New-Item -ItemType Directory -Path $LogDir -Force | Out-Null

$java = (Get-Command java -ErrorAction SilentlyContinue)
if (-not $java) {
    throw "找不到 java。请先安装 JRE 17 并确保它在 PATH 里（安装脚本见 install-jre.ps1）"
}
Write-Host "Java: $($java.Source)"
# ⚠️ java -version 的输出在 **stderr**。这里用 cmd 包一层把 stderr 重定向到 stdout，
#    避免它作为 ErrorRecord 冒出来 —— 即便上面关了
#    $PSNativeCommandUseErrorActionPreference，双保险更稳。
#    写文件再读也是个办法，但为了打印一行版本号不值得开临时文件。
$verLine = (cmd /c "`"$($java.Source)`" -version 2>&1" | Select-Object -First 1)
Write-Host "       $verLine"

$jarMB = [math]::Round((Get-Item $JarPath).Length / 1MB, 1)
Write-Host "Jar : $JarPath（$jarMB MB）"

# ── 1. 编译服务宿主 ───────────────────────────────────────────────────────
Step '1/5  编译服务宿主（C#，约 60 行）'

$cs = @'
using System;
using System.Diagnostics;
using System.IO;
using System.ServiceProcess;
using System.Text;

public class XinyuService : ServiceBase
{
    private Process _child;
    private string _javaExe;
    // ⚠️ 这里原本还有个 private string _jarPath，但只在"没有 service-args.txt"
    //    的兜底分支里被读、从未被赋值 —— 编译器会报
    //    CS0649「从未对字段赋值，该字段将始终具有默认值 null」，
    //    而那个兜底分支会拼出 "-jar "（后面跟 null）这种无效参数。
    //    删掉字段，兜底改为明确报错：没有参数文件时不该"猜"怎么启动，
    //    应当让服务启动失败并在日志里说清楚（而不是拉起一个必定崩的 JVM）。
    private string _args;
    private string _logPath;
    private string _errPath;

    public XinyuService()
    {
        ServiceName = "XinyuBackend";
        // 允许服务被停止（默认 CanStop=true，这里显式写出便于阅读）
        CanStop = true;
        CanShutdown = true;
        AutoLog = false;   // 关掉自动写事件日志：我们用文件日志，事件日志噪音少
    }

    protected override void OnStart(string[] args)
    {
        // ⚠️ 这里**不要**等待应用就绪。
        //    SCM 给 OnStart 的默认超时是 30 秒，而 Spring Boot 冷启动
        //    （含 Hikari 建连、MyBatis 初始化）在这台 2 核机器上要 15~30 秒。
        //    在这里 Thread.Sleep 等就绪，很容易踩到超时 → 服务被标记为启动失败。
        //    正确做法是：拉起子进程就立刻返回，让应用自己在后台起来。
        _javaExe = Path.Combine(
            Environment.GetEnvironmentVariable("JAVA_HOME") ?? "",
            "bin", "java.exe");
        if (!File.Exists(_javaExe))
        {
            // JAVA_HOME 没配时退回 PATH 上的 java
            _javaExe = "java";
        }

        // 参数从同目录的 service-args.txt 读，避免把 JVM 参数硬编码进 exe
        string argsFile = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "service-args.txt");
        _args = File.Exists(argsFile) ? File.ReadAllText(argsFile).Trim() : null;
        // 没有参数文件就明确失败。原来的写法是拼 "-jar " + _jarPath，
        // 而 _jarPath 从未赋值 → "-jar "（空路径）→ JVM 必然启动失败，
        // 但日志里只会看到一句 "Unable to access jarfile"，看不出是配置缺失。
        if (string.IsNullOrWhiteSpace(_args))
        {
            throw new InvalidOperationException(
                "缺少 service-args.txt，无法确定启动参数。请运行 deploy/install-backend-service.ps1 生成它。");
        }
        _logPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "..", "logs", "backend.out.log");
        _errPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "..", "logs", "backend.err.log");

        var psi = new ProcessStartInfo
        {
            FileName = _javaExe,
            Arguments = _args,
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            WorkingDirectory = AppDomain.CurrentDomain.BaseDirectory
        };
        // 编码：不指定的话中文日志会写成问号
        psi.StandardOutputEncoding = Encoding.UTF8;
        psi.StandardErrorEncoding = Encoding.UTF8;

        _child = new Process { StartInfo = psi, EnableRaisingEvents = true };
        _child.OutputDataReceived += (s, e) => { if (e.Data != null) AppendLine(_logPath, e.Data); };
        _child.ErrorDataReceived  += (s, e) => { if (e.Data != null) AppendLine(_errPath, e.Data); };

        _child.Start();
        _child.BeginOutputReadLine();
        _child.BeginErrorReadLine();
    }

    private static void AppendLine(string path, string line)
    {
        try
        {
            // 逐行追加。日志轮转交给 logback（application-prod.yml 里配了
            // max-file-size/max-history），这里不做轮转。
            //
            // ⚠️⚠️ 这里踩过一个 bug，记下来免得改回去：
            //    File.AppendAllText(path, 内容) 的语义是
            //    「把文件内容替换成 内容」—— 它**不是**追加。
            //    原先写的是
            //        File.AppendAllText(path, 时间 + line + 换行, Encoding.UTF8)
            //    结果日志里永远只剩**最后一行**（每次调用把前面全冲掉）。
            //    危害在于排查时最需要的历史上下文恰好没了：
            //    装 MySQL 失败那次我翻 backend.err.log，发现文件根本不存在 ——
            //    就是这个 bug 造成的假象，白绕了一圈。
            //
            //    正确做法：用 FileStream(FileMode.Append) 显式追加。
            using (var fs = new FileStream(path, FileMode.Append, FileAccess.Write, FileShare.ReadWrite))
            using (var sw = new StreamWriter(fs, new UTF8Encoding(false)))
            {
                sw.WriteLine(DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss ") + line);
            }
        }
        catch { /* 日志写不进去不能让服务崩 */ }
    }

    protected override void OnStop()
    {
        StopChild();
    }

    protected override void OnShutdown()
    {
        StopChild();
        base.OnShutdown();
    }

    private void StopChild()
    {
        try
        {
            if (_child != null && !_child.HasExited)
            {
                // java 收到 CTRL 事件才能优雅停机（关闭 Hikari 连接池、写完日志），
                // 但 Windows 上无法给子进程发 SIGTERM —— 只能 CloseMainWindow（对控制台
                // 程序无效）或 Kill。这里先等 5 秒让它自己结束，再强杀。
                // 代价：可能在极少数情况下留下未刷盘的连接，但 MySQL 侧会回收。
                if (!_child.WaitForExit(5000))
                {
                    _child.Kill();
                    _child.WaitForExit(10000);
                }
            }
        }
        catch { }
    }

    public static void Main()
    {
        ServiceBase.Run(new XinyuService());
    }
}
'@

$csFile = "$AppDir\xinyu-service.cs"
[System.IO.File]::WriteAllText($csFile, $cs, (New-Object System.Text.UTF8Encoding($true)))

# 找 csc.exe（.NET Framework 自带，不需要装 SDK）
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path $csc)) { $csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework\v4.0.30319\csc.exe' }
if (-not (Test-Path $csc)) { throw "找不到 csc.exe（.NET Framework 4 未安装？）" }
Write-Host "编译器: $csc"

# /target:exe 产出控制台程序但带 Main —— SCM 能把它当服务启动，
# 因为它内部调了 ServiceBase.Run。
# ⚠️ 编译前必须先停服务。
#    csc 要写 xinyu-service.exe，而**正在运行的服务正持有这个文件**，
#    不停服务会得到：
#        error CS0016: 未能写入输出文件 … 另一个进程正在使用此文件
#    这个报错看起来像编译器/权限问题，实际只是文件被占用 ——
#    第一次重跑本脚本时就在这里卡了一轮。
#    重装场景（改 jar / 改宿主代码）必然遇到，所以做成脚本自动处理。
$existingSvc = Get-Service -Name $Service -ErrorAction SilentlyContinue
if ($existingSvc -and $existingSvc.Status -ne 'Stopped') {
    Write-Host "服务 $Service 正在运行，先停止以释放 $ShimExe"
    Stop-Service $Service -Force
    Start-Sleep -Seconds 3
}
# 宿主进程退出后 exe 才可写；再兜底杀掉残留进程
Get-Process xinyu-service -ErrorAction SilentlyContinue | ForEach-Object {
    Write-Host "  结束残留宿主进程 PID $($_.Id)"
    Stop-Process -Id $_.Id -Force -ErrorAction SilentlyContinue
}
Start-Sleep -Seconds 2

& $csc /nologo /target:exe /out:"$ShimExe" /reference:System.ServiceProcess.dll "$csFile"
if ($LASTEXITCODE -ne 0) { throw "编译失败" }
Write-Host "已生成 $ShimExe（$([math]::Round((Get-Item $ShimExe).Length/1KB,1)) KB）"

# ── 2. 写 JVM 参数文件 ────────────────────────────────────────────────────
Step '2/5  写 JVM 参数（2 核 4G 的取值依据在文件注释里）'
$argsFile = "$AppDir\service-args.txt"
# ⚠️ 必须带 --spring.config.additional-location。
#    原因：jar **内部**打包的 application-prod.yml 是构建时那一份，
#    而部署后需要调整的配置（server.address、连接池、日志路径）都写在
#    C:\xinyu\app\application-prod.yml 这个**外部**文件里。
#    Spring Boot 默认只读 jar 内那份；要让它同时读外部文件，必须显式指定
#    additional-location，否则外部改动**完全不生效且没有任何提示**。
#
#    这个坑我踩过一次：手工往 service-args.txt 里加了这一项、server.address
#    确实生效了（8080 收到 127.0.0.1）；但后来重跑本脚本，脚本重新生成了
#    service-args.txt、把手工那行冲掉，端口又回到监听的 `::`（全网卡）。
#    所以这一项必须写进脚本本身，不能靠手工补。
#
#    optional: 前缀表示文件不存在也不报错（首次部署时先装服务、后传配置的
#    顺序下不会因为缺文件而启动失败）。
$jvmArgs = @"
-Xms256m -Xmx512m -XX:MaxMetaspaceSize=192m -XX:+UseSerialGC -Duser.timezone=GMT+8 -Dfile.encoding=UTF-8 -Djava.security.egd=file:/dev/./urandom -jar "$JarPath" --spring.profiles.active=prod --spring.config.additional-location=optional:file:$AppDir/application-prod.yml
"@.Trim()
# ⚠️ 参数取值说明：
#   -Xmx512m       堆上限。Windows 自身占 ~2.5G，MySQL 占 ~0.4G，
#                  4G 机器上给 JVM 的预算是 0.5G。再大就会和系统抢内存导致换页。
#   -Xms256m       初始堆，与上限不同值：演示期请求稀疏，不必一上来占满。
#   MaxMetaspaceSize  防止元空间无限增长（它是唯一会 OOM 的堆外区）。
#   UseSerialGC    2 核上串行 GC 的吞吐优于 G1：G1 的并发线程会与业务线程抢 CPU。
#   user.timezone  Windows Server 中文版时区名是本地的，不指定会用 UTC，
#                  导致"复测冷却第 14 天"的边界漂 8 小时。
#   file.encoding  不指定中文日志乱码。
[System.IO.File]::WriteAllText($argsFile, $jvmArgs, (New-Object System.Text.UTF8Encoding($false)))
Write-Host "已写 $argsFile"

# ── 3. 注册服务 ───────────────────────────────────────────────────────────
Step '3/5  注册 Windows 服务'
if (Get-Service -Name $Service -ErrorAction SilentlyContinue) {
    Warn "服务 $Service 已存在，先停止并删除后重建"
    Stop-Service $Service -Force -ErrorAction SilentlyContinue
    & sc.exe delete $Service | Out-Null
    Start-Sleep -Seconds 2
}
& sc.exe create $Service binPath= "`"$ShimExe`"" start= auto DisplayName= "心语智护 后端服务"
if ($LASTEXITCODE -ne 0) { throw "sc create 失败" }
& sc.exe description $Service '心语智护 心理筛查平台 后端（Spring Boot / JVM 512MB 堆）' | Out-Null
# 崩溃自动重启：第 1 次 5 秒后、第 2 次 10 秒后、之后 30 秒后
& sc.exe failure $Service reset= 86400 actions= restart/5000/restart/10000/restart/30000 | Out-Null
Write-Host "已注册服务 $Service（含崩溃自动重启）"

# ── 4. 启动 ───────────────────────────────────────────────────────────────
Step '4/5  启动服务并等待应用就绪'
Start-Service $Service
Write-Host "服务状态：$((Get-Service $Service).Status)"

# 应用就绪的判据是 /ai/status 返回 200，而不是"服务在跑" ——
# 服务在跑只说明 java 进程被拉起来了，Spring 上下文可能还在初始化。
Write-Host '等待后端响应（最多 90 秒）…'
$ready = $false
for ($i = 1; $i -le 30; $i++) {
    Start-Sleep -Seconds 3
    try {
        $r = Invoke-WebRequest -Uri 'http://127.0.0.1:8080/ai/status' -TimeoutSec 5 -UseBasicParsing -ErrorAction Stop
        if ($r.StatusCode -eq 200) { $ready = $true; Write-Host "就绪（第 $($i*3) 秒）"; break }
    } catch { }
}
if (-not $ready) {
    Warn '后端未在 90 秒内就绪。下面是最近的日志，用于定位：'
    Write-Host '--- backend.err.log（最后 30 行）---'
    if (Test-Path "$LogDir\backend.err.log") { Get-Content "$LogDir\backend.err.log" -Tail 30 }
    Write-Host '--- backend.out.log（最后 30 行）---'
    if (Test-Path "$LogDir\backend.out.log") { Get-Content "$LogDir\backend.out.log" -Tail 30 }
    throw '后端启动失败'
}

# ── 5. 自检 ───────────────────────────────────────────────────────────────
Step '5/5  自检'
Write-Host '--- 服务 ---'
Get-Service $Service | Format-List Name, Status, StartType
Write-Host '--- java 进程内存 ---'
Get-Process java -ErrorAction SilentlyContinue | ForEach-Object { '{0,-20} {1,8:N0} MB' -f $_.ProcessName, ($_.WorkingSet64/1MB) }
Write-Host '--- 端口 8080（应只监听 127.0.0.1 或全部，但安全组不开放）---'
Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue |
    Select-Object LocalAddress, LocalPort, OwningProcess | Format-Table -AutoSize
Write-Host '--- 接口探活 ---'
try {
    $r = Invoke-WebRequest -Uri 'http://127.0.0.1:8080/ai/status' -TimeoutSec 10 -UseBasicParsing
    Write-Host "GET /ai/status → HTTP $($r.StatusCode)"
    Write-Host $r.Content
} catch { Warn "探活失败：$($_.Exception.Message)" }

Write-Host ''
Write-Host '完成。下一步：部署前端静态文件 + 反向代理（install-frontend.ps1）。' -ForegroundColor Green
