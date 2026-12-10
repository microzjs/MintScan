# Download PP-OCRv4 Mobile ONNX models & dictionary from ModelScope (Domestic China Mirror)
# Usage: powershell -ExecutionPolicy Bypass -File .\scripts\download_ocr_models.ps1
$ErrorActionPreference = "Stop"

$targetDir = Join-Path $PSScriptRoot "..\app\src\main\assets\ocr"
New-Item -ItemType Directory -Force -Path $targetDir | Out-Null

$models = @(
    @{
        Name    = "ch_PP-OCRv4_det_mobile.onnx"
        MinSize = 100000
        Url     = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/onnx/PP-OCRv4/det/ch_PP-OCRv4_det_mobile.onnx"
    },
    @{
        Name    = "ch_PP-OCRv4_rec_mobile.onnx"
        MinSize = 100000
        Url     = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/onnx/PP-OCRv4/rec/ch_PP-OCRv4_rec_mobile.onnx"
    },
    @{
        Name    = "ch_ppocr_mobile_v2.0_cls_mobile.onnx"
        MinSize = 100000
        Url     = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/onnx/PP-OCRv4/cls/ch_ppocr_mobile_v2.0_cls_mobile.onnx"
    },
    @{
        Name    = "ppocr_keys_v1.txt"
        MinSize = 10000
        Url     = "https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/master/paddle/PP-OCRv4/rec/ch_PP-OCRv4_rec_mobile/ppocr_keys_v1.txt"
    }
)

foreach ($m in $models) {
    $dest = Join-Path $targetDir $m.Name
    if (Test-Path $dest) {
        $size = (Get-Item $dest).Length
        if ($size -ge $m.MinSize) {
            Write-Host "[SKIP] $($m.Name) already exists ($size bytes)"
            continue
        }
    }
    Write-Host "[DOWNLOAD] $($m.Name) from ModelScope..."
    Invoke-WebRequest -Uri $m.Url -OutFile $dest -UseBasicParsing
    $size = (Get-Item $dest).Length
    Write-Host "[OK] $($m.Name) ($size bytes)"
}

Write-Host "All PP-OCRv4 Mobile ONNX models and dictionary are ready in $targetDir"
