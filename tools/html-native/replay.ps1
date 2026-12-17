# Windows x64, PowerShell 7, offline. Use a fresh run directory.
param(
    [Parameter(Mandatory)][string]$Jar,
    [Parameter(Mandatory)][string]$Fixtures,
    [Parameter(Mandatory)][string]$Run,
    [Parameter(Mandatory)][string]$Jdk,
    [ValidateSet("Draft","Layout","Motion","Material")][string]$Mode = "Draft",
    [string]$Framefolio,
    [string]$Cache = "$HOME/.gradle/caches/modules-2/files-2.1"
)
$ErrorActionPreference = 'Stop'
$classes = @((Resolve-Path -LiteralPath $Jar).Path)
$cases = (Resolve-Path -LiteralPath $Fixtures).Path
$java = (Resolve-Path -LiteralPath "$Jdk/bin/java.exe").Path
$javac = (Resolve-Path -LiteralPath "$Jdk/bin/javac.exe").Path
foreach ($module in @("io.github.humbleui/skija-shared/0.143.18", "io.github.humbleui/types/0.2.0",
        "org.jetbrains/annotations/24.1.0", "com.google.code.gson/gson/2.11.0",
        "org.lwjgl/lwjgl/3.3.3", "org.lwjgl/lwjgl-opengl/3.3.3", "org.lwjgl/lwjgl-glfw/3.3.3")) {
    $group, $artifact, $version = $module.Split('/')
    $suffixes = @('')
    if ($group -eq 'org.lwjgl') { $suffixes += '-natives-windows' }
    foreach ($suffix in $suffixes) {
        $found = @(Get-ChildItem -Path "$Cache/$module/*/$artifact-$version$suffix.jar" -File)
        if ($found.Count -ne 1) { throw "Expected exactly one $module $suffix jar in Gradle cache" }
        $classes += $found[0].FullName
    }
}
$sources = @("$PSScriptRoot/DraftProbe.java")
$main = 'com.atom.lib.client.render.DraftProbe'
$output = 'native'
if ($Mode -eq 'Material') {
    $sources += "$PSScriptRoot/SurfaceProbe.java"
    $main = 'com.atom.lib.client.render.SurfaceProbe'
} elseif ($Mode -eq 'Motion') {
    $sources += "$PSScriptRoot/MotionProbe.java"
    $main = 'com.atom.lib.client.render.MotionProbe'
} elseif ($Mode -eq 'Layout') {
    if (!$Framefolio) { throw 'Layout mode requires the Framefolio checkout' }
    $main = 'LayoutProbe'
    $sources = @("$PSScriptRoot/LayoutProbe.java","$Framefolio/core/src/main/java/framefolio/core/model/Rect.java")
    foreach ($name in @('AlbumLayout','Axis','UiNode','LayoutEngine','LayoutSnapshot')) {
        $sources += "$Framefolio/ui/src/main/java/framefolio/ui/layout/$name.java"
    }
    $sources = @($sources | ForEach-Object { (Resolve-Path -LiteralPath $_).Path })
    foreach ($suffix in @('','-natives-windows')) {
        $yoga = @(Get-ChildItem -Path "$Cache/org.lwjgl/lwjgl-yoga/3.3.3/*/lwjgl-yoga-3.3.3$suffix.jar" -File)
        if ($yoga.Count -ne 1) { throw 'Expected one LWJGL Yoga 3.3.3 dependency per classifier' }
        $classes += $yoga[0].FullName
    }
    $cases = "$cases/styles.json"
    $output = 'layout.json'
}
$cp = $classes -join ';'
$dest = New-Item -Path $Run -ItemType Directory
Push-Location -LiteralPath $dest.FullName
try {
    Get-FileHash -LiteralPath ($classes + $sources) |
        Select-Object Hash, @{Name='name';Expression={Split-Path $_.Path -Leaf}} |
        ConvertTo-Json | Set-Content -Encoding utf8 dependencies.json
    & $javac -proc:none -encoding UTF-8 -d . -cp $cp @sources
    if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
    & $java "-Djava.io.tmpdir=$PWD" "-Dorg.lwjgl.system.SharedLibraryExtractPath=$PWD/lwjgl" `
        "-Duser.language=en" -cp ".;$cp" $main $cases $output 2>&1 |
        Tee-Object -FilePath run.txt
    if ($LASTEXITCODE -ne 0) { throw 'Replay failed' }
} finally {
    Pop-Location
}
