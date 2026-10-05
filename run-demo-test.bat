@echo off
chcp 65001 >nul
setlocal enabledelayedexpansion
title EduRepo - Trình Diễn Automation Test Báo Cáo Bảo Vệ

cd /d "%~dp0"

:: Tự động nhận diện JDK 25
if not defined JAVA_HOME (
    for /d %%D in ("%ProgramFiles%\Java\jdk-25*" "%ProgramFiles%\Eclipse Adoptium\jdk-25*" "%LocalAppData%\Programs\Eclipse Adoptium\jdk-25*") do (
        if exist "%%~fD\bin\java.exe" set "JAVA_HOME=%%~fD"
    )
)

:MENU
cls
echo ===============================================================================
echo        🎯 TRÌNH DIỄN AUTOMATION TEST BẢO VỆ ĐỒ ÁN - EDUREPO
echo ===============================================================================
echo.
echo   [1] Demo Test 1: AI RAG & Tool Calling (Chạy siêu nhanh 6s - Khuyên dùng)
echo       - Kiểm tra AI tự động gọi Tool tra cứu thời gian, thời tiết, tìm tài liệu.
echo.
echo   [2] Demo Test 2: Bảo mật OTP & Đồng thời (Chống Brute-force - 10s)
echo       - Kiểm tra SHA-256 OTP, chống vét cạn và xung đột đa luồng.
echo.
echo   [3] Demo Test 3: Kiểm thử Giao diện & Luồng Web (Public Pages - 12s)
echo       - Kiểm tra render mã HTTP 200 cho trang chủ, chi tiết khóa học, thư viện.
echo.
echo   [4] Demo Test 4: Quản lý Khóa học LMS & Chống IDOR (Service Test - 10s)
echo       - Kiểm tra logic phân hệ khóa học, xếp thứ tự bài học, chống truy cập lậu.
echo.
echo   [5] Chạy Toàn Bộ Test Suite (Full Regression Automation)
echo.
echo   [0] Thoát
echo ===============================================================================
set /p choice="👉 Nhập lựa chọn của bạn (1-5, hoặc 0 để thoát): "

if "%choice%"=="1" goto TEST_AI
if "%choice%"=="2" goto TEST_SECURITY
if "%choice%"=="3" goto TEST_WEB
if "%choice%"=="4" goto TEST_COURSE
if "%choice%"=="5" goto TEST_ALL
if "%choice%"=="0" goto EXIT
goto MENU

:TEST_AI
cls
echo -------------------------------------------------------------------------------
echo 🚀 ĐANG CHẠY: com.hieu.edurepo.service.ToolCallingAssistantTest
echo 🎯 Ý NGHĨA: Kiểm thử AI tự động gọi các hàm nghiệp vụ Java (Tool Calling)
echo -------------------------------------------------------------------------------
echo.
call .\mvnw.cmd test -Dtest=ToolCallingAssistantTest
echo.
echo [Hoàn thành] Bấm phím bất kỳ để quay lại Menu...
pause >nul
goto MENU

:TEST_SECURITY
cls
echo -------------------------------------------------------------------------------
echo 🚀 ĐANG CHẠY: com.hieu.edurepo.service.OtpConcurrencySecurityTest
echo 🎯 Ý NGHĨA: Kiểm thử bảo mật OTP băm SHA-256 và xử lý đồng thời đa luồng
echo -------------------------------------------------------------------------------
echo.
call .\mvnw.cmd test -Dtest=OtpConcurrencySecurityTest
echo.
echo [Hoàn thành] Bấm phím bất kỳ để quay lại Menu...
pause >nul
goto MENU

:TEST_WEB
cls
echo -------------------------------------------------------------------------------
echo 🚀 ĐANG CHẠY: com.hieu.edurepo.controller.PublicPagesRenderingTest
echo 🎯 Ý NGHĨA: Kiểm thử tầng Controller & Thymeleaf render các trang công khai
echo -------------------------------------------------------------------------------
echo.
call .\mvnw.cmd test -Dtest=PublicPagesRenderingTest
echo.
echo [Hoàn thành] Bấm phím bất kỳ để quay lại Menu...
pause >nul
goto MENU

:TEST_COURSE
cls
echo -------------------------------------------------------------------------------
echo 🚀 ĐANG CHẠY: com.hieu.edurepo.service.CourseSystemTest
echo 🎯 Ý NGHĨA: Kiểm thử logic phân hệ Khóa học trực tuyến LMS & chống gian lận
echo -------------------------------------------------------------------------------
echo.
call .\mvnw.cmd test -Dtest=CourseSystemTest
echo.
echo [Hoàn thành] Bấm phím bất kỳ để quay lại Menu...
pause >nul
goto MENU

:TEST_ALL
cls
echo -------------------------------------------------------------------------------
echo 🚀 ĐANG CHẠY TOÀN BỘ SUITE KIỂM THỬ TỰ ĐỘNG
echo ⏳ Lưu ý: Quá trình này sẽ chạy qua 307 tests trong khoảng 2 - 3 phút.
echo -------------------------------------------------------------------------------
echo.
call .\mvnw.cmd test
echo.
echo [Hoàn thành] Bấm phím bất kỳ để quay lại Menu...
pause >nul
goto MENU

:EXIT
exit /b 0
