<#
Saves a picture of the running app for the Store listing: the real window, unchanged,
in the middle of a plain 1920 x 1080 background. The Store wants at least 1366 x 768.
scripts/test-msix.ps1 uses it while the installed app is running. With -Press it first
presses the button with this text.
#>
param([Parameter(Mandatory)][int]$ProcessId, [Parameter(Mandatory)][string]$Output, [string]$Press)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class Windowing {
    public struct Box { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window, out Box box);
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr window, IntPtr target, uint flags);
    [DllImport("user32.dll")] public static extern IntPtr SetThreadDpiAwarenessContext(IntPtr kind);
    [DllImport("dwmapi.dll")] public static extern int DwmGetWindowAttribute(IntPtr window, int what, out Box box, int size);
}
'@
[void][Windowing]::SetThreadDpiAwarenessContext([IntPtr]-4)  # real pixels, also on an enlarged screen
$window = (Get-Process -Id $ProcessId).MainWindowHandle
if ($Press) {
    Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
    $named = New-Object Windows.Automation.PropertyCondition ([Windows.Automation.AutomationElement]::NameProperty), $Press
    $button = [Windows.Automation.AutomationElement]::FromHandle($window).FindFirst('Descendants', $named)
    if (-not $button) { throw "There is no button '$Press'." }
    $button.GetCurrentPattern([Windows.Automation.InvokePattern]::Pattern).Invoke()
    Start-Sleep -Seconds 2
}
$outer = New-Object Windowing+Box
$seen = New-Object Windowing+Box
if (-not [Windowing]::GetWindowRect($window, [ref]$outer)) { throw 'The window has no size.' }
# Windows keeps a few invisible pixels around a window. 9 asks for the part that people see.
if ([Windowing]::DwmGetWindowAttribute($window, 9, [ref]$seen, 16) -ne 0) { $seen = $outer }

$whole = New-Object Drawing.Bitmap ($outer.Right - $outer.Left), ($outer.Bottom - $outer.Top)
$pen = [Drawing.Graphics]::FromImage($whole)
$handle = $pen.GetHdc()
$drawn = [Windowing]::PrintWindow($window, $handle, 2)       # 2 = the complete content
$pen.ReleaseHdc($handle)
$pen.Dispose()
if (-not $drawn) { throw 'Windows could not draw the window.' }

$width = $seen.Right - $seen.Left
$height = $seen.Bottom - $seen.Top
if ($width -gt 1920 -or $height -gt 1080) { throw "The window ($width x $height) does not fit into the picture." }
$picture = New-Object Drawing.Bitmap 1920, 1080
$pen = [Drawing.Graphics]::FromImage($picture)
$pen.Clear([Drawing.Color]::FromArgb(222, 226, 230))
$target = New-Object Drawing.Rectangle ([int]((1920 - $width) / 2)), ([int]((1080 - $height) / 2)), $width, $height
$pen.DrawImage($whole, $target, ($seen.Left - $outer.Left), ($seen.Top - $outer.Top), $width, $height, [Drawing.GraphicsUnit]::Pixel)
$pen.Dispose()
$picture.Save($Output, [Drawing.Imaging.ImageFormat]::Png)
Write-Host "Picture of the real window ($width x $height): $Output"
