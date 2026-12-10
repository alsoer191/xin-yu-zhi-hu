<#
    install-frontend-proxy.ps1 —— 部署前端静态文件 + 反向代理（Windows，零依赖）

    ── 为什么不用 IIS / nginx ──
    · IIS：功能完整，但需要 Get-WindowsFeature 在线装角色，还要单独下载
      URL Rewrite 模块（微软下载站的正则重写模块约 4MB）。本机部署 MySQL 时
      已经因为"脚本下载外网文件不稳定"耽误过时间 —— 每多一个下载点就多一个失败点。
      而且 IIS 常驻约 150~250MB，这台机器只有 3.86GB。
    · nginx for Windows：官方明确标注为"实验性"，且需要额外下载 zip。

    我们实际只需要两件事：
      ① 把 dist 目录当静态站点发出去
      ② 把 /api/xxx 抹掉 /api 前缀转发给 127.0.0.1:8080

    所以用 PowerShell + Add-Type 现场编译一个 C# 的 HttpListener 服务，
    约 150 行，产物几十 KB，常驻约 40~60MB。零下载、零依赖。

    ── 关键技术点 ──
    ① **必须抹掉 /api 前缀**。前端 request.js 的 baseURL 是 '/api'，
       而后端 Controller 映射的是不带 /api 的路径（/auth/login）。
       不抹前缀的话每个接口都 404，而浏览器 F12 里看到的请求路径完全正常 ——
       这类问题很难归因。见 vite.config 里 apiProxy 的注释。
    ② **SPA 回退**：非 /api、非静态文件的请求要返回 index.html，
       否则用户在 /student/home 上按 F5 会 404（前端是 history 路由）。
    ③ 登录接口要能拿到真实客户端 IP：转发 X-Forwarded-For，
       否则审计日志里所有登录都是 127.0.0.1，失去排查价值。

    用法：powershell -NoProfile -File C:\xinyu\deploy\install-frontend-proxy.ps1
#>

$ErrorActionPreference = 'Stop'

# ⚠️ 与 install-backend-service.ps1 同一个坑：sc.exe / csc.exe 这类原生命令
#    把用法与错误信息写到 stderr，而 ErrorActionPreference='Stop' 会让
#    PowerShell 5.1 把原生命令的 stderr 当成终止性错误，脚本在中途直接退出。
#    症状是"能看到正确输出，然后就没下文了"，很容易误判成脚本被截断。
$PSNativeCommandUseErrorActionPreference = $false

$Base     = 'C:\xinyu'
$WebRoot  = "$Base\web"          # 前端 dist 解压到这里
$AppDir   = "$Base\proxy"
$ShimExe  = "$AppDir\xinyu-proxy.exe"
$Service  = 'XinyuWeb'
$Port     = 80
$Backend  = 'http://127.0.0.1:8080'
$LogFile  = "$Base\logs\install-proxy.log"

New-Item -ItemType Directory -Path "$Base\logs", $AppDir -Force | Out-Null
function W([string]$m) { Write-Output $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }

W "=== 部署前端 + 反向代理 $(Get-Date -Format 'HH:mm:ss') ==="

if (-not (Test-Path "$WebRoot\index.html")) {
    throw "找不到 $WebRoot\index.html —— 请先解压前端 dist（install-frontend.ps1 的前置步骤）"
}
W "前端目录: $WebRoot"

# ── 编译服务宿主 ────────────────────────────────────────────────────────────
W '编译反向代理（C#，约 150 行）'

$cs = @'
using System;
using System.IO;
using System.Net;
using System.ServiceProcess;
using System.Text;
using System.Threading;

public class XinyuProxy : ServiceBase
{
    private HttpListener _listener;
    private Thread _thread;
    private volatile bool _running;
    private string _webRoot;
    private string _backend;
    private string _logPath;
    private readonly object _logLock = new object();

    public XinyuProxy()
    {
        ServiceName = "XinyuWeb";
        CanStop = true;
        CanShutdown = true;
        AutoLog = false;
    }

    private void Log(string msg)
    {
        try
        {
            lock (_logLock)
            {
                File.AppendAllText(_logPath,
                    DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss ") + msg + Environment.NewLine,
                    Encoding.UTF8);
            }
        }
        catch { }
    }

    protected override void OnStart(string[] args)
    {
        // 参数从同目录的 proxy-config.txt 读，便于改端口而不必重编译
        string cfg = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "proxy-config.txt");
        string webRoot = @"C:\xinyu\web";
        string backend = "http://127.0.0.1:8080";
        int port = 80;
        if (File.Exists(cfg))
        {
            foreach (string line in File.ReadAllLines(cfg))
            {
                string[] kv = line.Split(new[] { '=' }, 2);
                if (kv.Length != 2) continue;
                string k = kv[0].Trim(), v = kv[1].Trim();
                if (k == "webRoot") webRoot = v;
                else if (k == "backend") backend = v;
                else if (k == "port") int.TryParse(v, out port);
            }
        }
        _webRoot = webRoot;
        _backend = backend.TrimEnd('/');
        _logPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "..", "logs", "proxy.log");

        _listener = new HttpListener();
        // ⚠️ 监听 http://+:80/ 需要管理员权限（或 urlacl 授权）。
        //    以 Windows 服务（LocalSystem）运行天然满足，这也是选服务方式的原因之一。
        _listener.Prefixes.Add("http://+:" + port + "/");
        _listener.Start();
        _running = true;
        _thread = new Thread(Loop) { IsBackground = true };
        _thread.Start();
        Log("started on port " + port + ", webRoot=" + _webRoot + ", backend=" + _backend);
    }

    private void Loop()
    {
        while (_running)
        {
            HttpListenerContext ctx;
            try { ctx = _listener.GetContext(); }
            catch { if (!_running) return; continue; }
            // 每个请求丢到线程池：HttpListener 是同步的，
            // 在接收线程里直接处理会让并发请求排队
            ThreadPool.QueueUserWorkItem(_ => Handle(ctx));
        }
    }

    private void Handle(HttpListenerContext ctx)
    {
        try { Dispatch(ctx); }
        catch (Exception ex)
        {
            Log("ERROR " + ctx.Request.RawUrl + " : " + ex.Message);
            try { ctx.Response.StatusCode = 500; ctx.Response.Close(); } catch { }
        }
    }

    private void Dispatch(HttpListenerContext ctx)
    {
        string raw = ctx.Request.RawUrl ?? "/";
        string path = raw;
        int q = path.IndexOf('?');
        if (q >= 0) path = path.Substring(0, q);

        if (path.StartsWith("/api/", StringComparison.OrdinalIgnoreCase) || path.Equals("/api", StringComparison.OrdinalIgnoreCase))
        {
            ProxyToBackend(ctx, raw, path);
            return;
        }
        ServeStatic(ctx, path);
    }

    private void ProxyToBackend(HttpListenerContext ctx, string raw, string path)
    {
        // ⚠️ 抹掉 /api 前缀。前端 baseURL='/api'，后端 Controller 路径不带 /api。
        //    不抹的话每个接口 404，而 F12 里看到的请求路径是对的 —— 很难查。
        string target = path.Substring(4);
        if (target.Length == 0) target = "/";
        int qi = raw.IndexOf('?');
        string query = qi >= 0 ? raw.Substring(qi) : "";
        string url = _backend + target + query;

        HttpWebRequest req = (HttpWebRequest)WebRequest.Create(url);
        req.Method = ctx.Request.HttpMethod;
        req.Timeout = 60000;
        req.ReadWriteTimeout = 60000;
        req.AllowAutoRedirect = false;
        req.KeepAlive = false;

        // 转发请求头（跳过 Host / Connection 这类由 HttpWebRequest 自己管的）
        foreach (string key in ctx.Request.Headers.AllKeys)
        {
            if (key == null) continue;
            string lk = key.ToLowerInvariant();
            if (lk == "host" || lk == "connection" || lk == "content-length") continue;
            try
            {
                if (lk == "content-type") req.ContentType = ctx.Request.Headers[key];
                else req.Headers[key] = ctx.Request.Headers[key];
            }
            catch { }
        }
        // 审计日志要记录真实客户端 IP；不转发的话所有登录都记成 127.0.0.1
        string xff = ctx.Request.Headers["X-Forwarded-For"];
        string clientIp = ctx.Request.RemoteEndPoint != null ? ctx.Request.RemoteEndPoint.Address.ToString() : "";
        req.Headers["X-Forwarded-For"] = string.IsNullOrEmpty(xff) ? clientIp : (xff + ", " + clientIp);

        // 请求体转发
        if (ctx.Request.HasEntityBody)
        {
            req.ContentLength = ctx.Request.ContentLength64;
            using (Stream src = ctx.Request.InputStream, dst = req.GetRequestStream())
            {
                byte[] buf = new byte[81920];
                int n;
                while ((n = src.Read(buf, 0, buf.Length)) > 0) dst.Write(buf, 0, n);
            }
        }

        HttpWebResponse resp = null;
        try { resp = (HttpWebResponse)req.GetResponse(); }
        catch (WebException wex) { resp = wex.Response as HttpWebResponse; }

        if (resp == null)
        {
            ctx.Response.StatusCode = 502;
            byte[] msg = Encoding.UTF8.GetBytes("{\"code\":502,\"msg\":\"后端未响应\"}");
            ctx.Response.ContentType = "application/json; charset=utf-8";
            ctx.Response.OutputStream.Write(msg, 0, msg.Length);
            ctx.Response.Close();
            return;
        }

        ctx.Response.StatusCode = (int)resp.StatusCode;
        foreach (string key in resp.Headers.AllKeys)
        {
            string lk = key.ToLowerInvariant();
            if (lk == "transfer-encoding" || lk == "content-length" || lk == "connection") continue;
            try { ctx.Response.Headers[key] = resp.Headers[key]; } catch { }
        }
        using (Stream src = resp.GetResponseStream())
        {
            if (src != null) src.CopyTo(ctx.Response.OutputStream);
        }
        ctx.Response.Close();
    }

    private void ServeStatic(HttpListenerContext ctx, string path)
    {
        if (ctx.Request.HttpMethod != "GET" && ctx.Request.HttpMethod != "HEAD")
        {
            ctx.Response.StatusCode = 405;
            ctx.Response.Close();
            return;
        }

        string rel = Uri.UnescapeDataString(path).TrimStart('/');
        if (rel.Length == 0) rel = "index.html";
        string full = Path.GetFullPath(Path.Combine(_webRoot, rel.Replace('/', Path.DirectorySeparatorChar)));

        // 目录穿越防护：请求 ../../ 之类时必须挡住
        if (!full.StartsWith(Path.GetFullPath(_webRoot), StringComparison.OrdinalIgnoreCase))
        {
            ctx.Response.StatusCode = 403;
            ctx.Response.Close();
            return;
        }

        // SPA 回退：非静态文件的路径交给 index.html，
        // 否则用户在 /student/home 按 F5 会 404（前端是 history 路由）
        if (!File.Exists(full))
        {
            if (Path.HasExtension(rel)) { ctx.Response.StatusCode = 404; ctx.Response.Close(); return; }
            full = Path.Combine(_webRoot, "index.html");
        }

        if (!File.Exists(full)) { ctx.Response.StatusCode = 404; ctx.Response.Close(); return; }

        ctx.Response.ContentType = MimeOf(full);
        // index.html 不缓存：否则重新部署后用户仍拿到旧版本，
        // 出现"后端已更新、前端还是旧的"这种前后端不匹配的现象。
        // 带 hash 的静态资源（Vite 产物）可以长缓存。
        bool isIndex = Path.GetFileName(full).Equals("index.html", StringComparison.OrdinalIgnoreCase);
        ctx.Response.Headers["Cache-Control"] = isIndex ? "no-cache, no-store, must-revalidate" : "public, max-age=31536000";
        ctx.Response.Headers["X-Content-Type-Options"] = "nosniff";

        byte[] data = File.ReadAllBytes(full);
        ctx.Response.ContentLength64 = data.Length;
        if (ctx.Request.HttpMethod == "GET") ctx.Response.OutputStream.Write(data, 0, data.Length);
        ctx.Response.Close();
    }

    private static string MimeOf(string file)
    {
        switch (Path.GetExtension(file).ToLowerInvariant())
        {
            case ".html": return "text/html; charset=utf-8";
            case ".js":   return "application/javascript; charset=utf-8";
            case ".mjs":  return "application/javascript; charset=utf-8";
            case ".css":  return "text/css; charset=utf-8";
            case ".json": return "application/json; charset=utf-8";
            case ".svg":  return "image/svg+xml";
            case ".png":  return "image/png";
            case ".jpg":
            case ".jpeg": return "image/jpeg";
            case ".gif":  return "image/gif";
            case ".webp": return "image/webp";
            case ".ico":  return "image/x-icon";
            case ".woff": return "font/woff";
            case ".woff2":return "font/woff2";
            case ".ttf":  return "font/ttf";
            case ".map":  return "application/json; charset=utf-8";
            case ".txt":  return "text/plain; charset=utf-8";
            default:      return "application/octet-stream";
        }
    }

    protected override void OnStop()
    {
        _running = false;
        try { if (_listener != null) _listener.Stop(); } catch { }
        Log("stopped");
    }

    protected override void OnShutdown() { OnStop(); base.OnShutdown(); }

    public static void Main()
    {
        ServiceBase.Run(new XinyuProxy());
    }
}
'@

$csFile = "$AppDir\xinyu-proxy.cs"
[System.IO.File]::WriteAllText($csFile, $cs, (New-Object System.Text.UTF8Encoding($true)))

$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
if (-not (Test-Path $csc)) { $csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework\v4.0.30319\csc.exe' }
if (-not (Test-Path $csc)) { throw '找不到 csc.exe（.NET Framework 4 未安装？）' }
W "编译器: $csc"

& $csc /nologo /target:exe /out:"$ShimExe" /reference:System.ServiceProcess.dll "$csFile" *> $null
if (-not (Test-Path $ShimExe)) { throw '编译失败' }
W ("已生成 " + [math]::Round((Get-Item $ShimExe).Length/1KB,1) + " KB")

# ── 配置文件 ────────────────────────────────────────────────────────────────
$cfg = "webRoot=$WebRoot`r`nbackend=$Backend`r`nport=$Port`r`n"
[System.IO.File]::WriteAllText("$AppDir\proxy-config.txt", $cfg, (New-Object System.Text.UTF8Encoding($false)))
W "已写 proxy-config.txt"

# ── 注册并启动服务 ──────────────────────────────────────────────────────────
W '注册 Windows 服务 XinyuWeb'
if (Get-Service -Name $Service -ErrorAction SilentlyContinue) {
    W '服务已存在，先停止删除再重建'
    Stop-Service $Service -Force -ErrorAction SilentlyContinue
    & sc.exe delete $Service *> $null
    Start-Sleep -Seconds 2
}
& sc.exe create $Service binPath= "`"$ShimExe`"" start= auto DisplayName= "心语智护 前端站点" *> $null
& sc.exe description $Service '心语智护 前端静态站点 + /api 反向代理（C# HttpListener）' *> $null
& sc.exe failure $Service reset= 86400 actions= restart/5000/restart/10000/restart/30000 *> $null
Start-Service $Service
W ("服务状态: " + (Get-Service $Service).Status)

Write-Output ''
Write-Output '--- 端口 80 ---'
Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue |
    Select-Object LocalAddress, LocalPort | Format-Table -AutoSize | Out-String | Write-Output
Write-Output '--- 内存 ---'
Get-Process xinyu-proxy -ErrorAction SilentlyContinue | ForEach-Object { Write-Output ("  {0:N0} MB" -f ($_.WorkingSet64/1MB)) }

Write-Output ''
Write-Output 'RESULT: OK'
