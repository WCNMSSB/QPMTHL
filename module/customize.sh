#!/system/bin/sh
# Magisk app install only. Let Magisk manage the two read-only application overlays.
[ "$BOOTMODE" = true ] || abort "请在已启动的系统中用 Magisk 安装"
[ "$(getprop ro.product.device)" = eureka ] || abort "仅适配 Quest 3 (eureka)"
[ "$(getprop ro.build.version.sdk)" = 34 ] || abort "当前版本只针对 Android 14"
[ "$(getprop ro.product.cpu.abi)" = arm64-v8a ] || abort "需要 arm64-v8a"
[ "$(getprop sys.boot_completed)" = 1 ] || abort "请等待系统完成启动"
ui_print "- 检查文件完整性与同名应用"
(cd "$MODPATH" && sha256sum -c checksums.txt) || abort "模块文件校验失败"
panel_font=system/app/QPHConnect/PICOSansR.ttf
[ -f "$MODPATH/$panel_font" ] && [ ! -L "$MODPATH/$panel_font" ] &&
  [ "$(sha256sum "$MODPATH/$panel_font" | cut -d ' ' -f 1)" = 0a396488edcfe1afd0b70cd6c127a285de03aa66a613dc2a97a13a93c0d3022f ] ||
  abort "互联 VR 面板字体缺失或不匹配"
allow_qph_updates=false
known_update() {
    # Compare only entries belonging to this application, after digest, package and directory.
    digest=$1
    shift 3
    for candidate in "$@"; do
        [ "$digest" = "$candidate" ] && return 0
    done
    return 1
}
check_package() {
    installed="$(pm path "$1" 2>/dev/null)"
    case "$installed" in
        *'
'*) abort "检测到多份 APK，保留现有 $1 并停止安装" ;;
    esac
    case "$installed" in
        "") ;;
        "package:/system/app/$2/$2.apk")
            [ -f "/data/adb/modules/qph_quest3/system/app/$2/$2.apk" ] || abort "$1 已由其他模块提供"
            ;;
        package:/data/app/*/base.apk)
            path=${installed#package:}
            current=$(sha256sum "$path" 2>/dev/null) || abort "无法核对用户区应用 $1"
            current=${current%% *}
            target=$(sha256sum "$MODPATH/system/app/$2/$2.apk") || abort "无法核对新版 $1"
            if [ "$current" = "${target%% *}" ]; then
                ui_print "- $1 用户区 APK 已与模块一致。后续请核对活动安装路径"
            elif [ "$allow_qph_updates" = true ] && known_update "$current" "$@"; then
                ui_print "- 已核实 $1 是同签名的 0.2.15 至 0.2.32 测试版。由 Android 在下次正常开机时选择较新版本"
            else
                abort "已有其他来源的同名应用 $1，保留原应用与数据"
            fi
            ;;
        *) abort "已有同名应用 $1，本模块不会卸载或覆盖它" ;;
    esac
}
check_package com.picovr.picostreamassistant QPHConnect 89662f253a0a3c8adf743520fad1c7e1d4cf201841a939a7ac26890e517a8051 cc2a82a2310efbdc04f99573f7a50e41488efc5c2b50263821ad4c7f7066fa00 41d71f2e8f0f3f74d3eb948ce8bbff8fe1f0b0189087f08dc223e1a9ac0271e4 441c8dd58165f3428f7815badc12ccf57c4c6ffe3efde57c934c5c93267496e0 e875bd2d3f5e0fe33e944a58a779c4cf9da839af8229be48aa09c5935b99dd7a a3f463deac9993ee0f6efd667cb07b8bb3fda653abf705c1695c0436aff50475 b81b35b3d190e8f49921f747c4093408390913348b36b744481424e376ce392b ac50be8d66ed88a1040f9de1629b403c7741bd56227da4f03ab41c2f4ef72064 2cf0922730231b90bc8b0305c35b37aa2a38eea4378ad9354ab4f41a2ada64e6 69bf7d0f2ce775251c8a03fe9e6fc5ecdb277d777bbc5f46c5e1edfdb6690ed6 89c5cbc3a53abedf2d777f21af80b9c86f678b64ddb27aae2793e0fd957454d1 b285c1ccc86f8b7900cc059b76f08284d6a14679f641cb7b2204c734d1714443 0a62b989707a8fdb3b697f17ff0896a3ac3aaef2937f731568cbc95c26d17cd8 6cca4f76892a782301bb79fd9f641d921154ab60e50471f33395b1ab8a174e02 41a892a7aff35548bc4a590fbf7eaa3a24feb4d47cb29f771fe69d954a745b97 eb54fb321ac5ad029bec815a9e7ae46e17a2838d08ac4f561f4c2fab73a58e1a eff55b462d65c208dae7a1617056962a86f02ae840dc4f863061557c8a110fe8 100361b0eea2383f9e6780ede9be492a948af07a54aa962959f3d1f9bf8b828d
check_package com.pvr.swift QPHTracker c6b707f001fdb770c6f7a93aadabf3afe9b68052a1b06b1b0e2bb75b0a2b84e7 84a5275feabbd19cb1fadb2e95c8bfd715143298d00a2ca8639ea4d8a9796bcd b7a49dbfa6b3b5161d601da2c1461ab9766fbc0f111ad8c06f52bcc628e424b8 55189e3991dd45390726d540581e2819b9b1e085cfb0f74e91f1d278f627a693 4d9d9b62c8e7e710d78a9f60968a256367d738af8622f4f3391ebaa07ca7f292 d83030665331c567f352120ed8740b275108a6d2559cb024364a090c96d3a729 c63fb3ea41a26dce38801fe49e441955462879fbc5a56b7e630d48d2cbb55c39 349d8c592a619903a1335840941d5143f6f0d8743db93878a4adb0ad1a9d92f7 d64be0fccfcefe18e6d484d8c4c69aede743579f24d25ee0460dfdaace4270b0 36cb39ce8d03c6e64a09569d47af32cebc6286c615b83c24c009416b3fba60a7 3a8da6c80b17cc5bd30b24709c8d46f9d17f4c7714924757772ebdfeab084aa3 da288686afd750c0cbc515be0ba66af76a60877197746f0314ad8e07986d1107 9fcada97945885a37407fc21306bc933849f97d1dae067b6215245ccbab2b4b5 093000a9ca8aa2a6b73892f1a1395b270fd5d471f567839d943947b978c6b54e a5adc8d04413a409d8fc191e62888130634ce83a8f567e2393a5a3fb30ee7dec 5c13279e3786da78135817d74891464149dc05cc7e80b750a0e432dd88a74e41 eddb7188d365d5cdd5c61e28cda5e11ea39ebee6b502ae82dd7af41c50eb98b8 abdfbc4d59516e542a3a9b90643846ccd4b9c19d02cc7c583d5ec2f4a6244483
set_perm_recursive "$MODPATH/system" 0 0 0755 0644
set_perm "$MODPATH/system/app/QPHTracker/dk/qph-dk-input" 0 0 0755
ui_print "- 挂载两个应用、互联字体和 1.0 原厂输入程序。保留应用数据与配对"
ui_print "- 开发版已接入原厂解算。真人校准、游戏和正式版无线仍需验收"
ui_print "- 重启后可从本模块的操作按钮打开追踪器"
