<#
    remote-run.ps1 —— 通过 SSH 执行一段 PowerShell 的**辅助封装**（本地运行）。

    ── 它解决什么问题 ──
    在 Windows 上通过 SSH 执行远程 PowerShell，有两个坑，我在部署过程中都踩了：

    坑一：**命令行长度上限**。
      `ssh host "powershell -Command ..."` 走的是 Windows 命令行，
      参数总长上限约 8191 字符。把脚本 base64 后塞进命令行，
      超过 ~3000 字符的脚本就会报「命令行太长」。

    坑二：**stdin 传脚本会被按 GBK 解析**。
      把脚本内容直接管道给 `powershell -Command -`，远端 PowerShell 5.1
      在中文 Windows 上按 GBK 读 stdin —— 脚本里的中文注释会被解码成乱码，
      进而变成语法错误（报「意外的标记」+ 一堆乱码中文，很难归因）。

    坑三：**远端写 stderr 会破坏 SSH 的 CLIXML 解析**。
      `curl.exe`/`tar.exe` 的进度输出带回车与控制字符，
      PowerShell 会把远端 stderr 当 CLIXML 反序列化，解析失败直接中断管道。

    ── 本封装的做法 ──
      1. 脚本转 UTF-16LE 并 base64（纯 ASCII，任何编码下都安全）
      2. 通过 **stdin** 把 base64 送过去（不受命令行长度限制）
      3. 远端只做一件事：`$input | %{ ... }` 收下 base64 → 解码 → Invoke-Expression
         注意：远端那行 wrapper 很短且全 ASCII，不会触发坑一/坑二
      4. 远端脚本内部如需调用会写 stderr 的程序，由调用方自己重定向到文件

    用法（在本机 PowerShell 里）：
        $env:XINYU_SSH_KEY = "$env:USERPROFILE\.ssh\xinyu_deploy"
        . scripts\remote-run.ps1
        Invoke-RemoteScript -Server 8.154.41.123 -User Administrator -ScriptBlock {
            Get-Service MySQL84
        }
#>

$script:XinyuSshKey  = if ($env:XINYU_SSH_KEY) { $env:XINYU_SSH_KEY } else { "$env:USERPROFILE\.ssh\xinyu_deploy" }
$script:XinyuServer = if ($env:XINYU_SERVER)  { $env:XINYU_SERVER }  else { '8.154.41.123' }
$script:XinyuUser   = if ($env:XINYU_USER)    { $env:XINYU_USER }    else { 'Administrator' }

function Invoke-RemoteScript {
    <#
        把一段 PowerShell 脚本送到远端执行，返回其输出（字符串数组）。

        $ScriptBlock 可以是 [scriptblock]（推荐，本机会先做语法检查）
        或 [string]。
    #>
    param(
        [Parameter(Mandatory = $true)]$ScriptBlock,
        [string]$Server = $script:XinyuServer,
        [string]$User = $script:XinyuUser,
        [string]$SshKey = $script:XinyuSshKey,
        [string]$Label = ''
    )

    $code = if ($ScriptBlock -is [scriptblock]) { $ScriptBlock.ToString() } else { [string]$ScriptBlock }

    # 本机先做一次语法检查：把语法错误挡在本地，
    # 而不是让它变成远端一段看不懂的报错（远端报错还带乱码中文）
    $tokens = $null; $errors = $null
    [void][System.Management.Automation.Language.Parser]::ParseInput($code, [ref]$tokens, [ref]$errors)
    if ($errors -and $errors.Count -gt 0) {
        throw "脚本语法错误（本机检出）：$($errors[0].Message) @ 行 $($errors[0].Extent.StartLineNumber)"
    }

    # UTF-16LE + base64：纯 ASCII，抗任何编码转换
    $b64 = [Convert]::ToBase64String([System.Text.Encoding]::Unicode.GetBytes($code))

    # 远端 wrapper 必须**极短且全 ASCII**（要走进命令行长度限制内）
    $wrapper = "`$b=[Console]::In.ReadToEnd();" +
               "Invoke-Expression ([Text.Encoding]::Unicode.GetString([Convert]::FromBase64String(`$b.Trim())))"

    $sshArgs = @('-i', $SshKey, '-o', 'BatchMode=yes', '-o', 'StrictHostKeyChecking=no',
                 "$User@$Server", "powershell -NoProfile -Command `"$wrapper`"")

    if ($Label) { Write-Host "  → 远端执行：$Label" -ForegroundColor DarkGray }
    $out = $b64 | & ssh @sshArgs 2>&1
    return $out
}

function Write-RemoteOut {
    param($Output, [string]$Indent = '    ')
    foreach ($line in @($Output)) {
        # SSH 会把远端 stderr 混进来，通常是原生程序的进度/警告，
        # 这里原样打印但加缩进，便于分辨
        Write-Host ($Indent + [string]$line)
    }
}
