# Top-level Makefile — 代理到 kpm/ 与 android/
#
# 变量（可通过环境或命令行传入）：
#   KP_DIR        KernelPatch 源码目录（必需）
#   ANDROID_SDK   Android SDK 目录（可选，构建 APK 需要）
#
# 示例：
#   make kpm KP_DIR=/abs/path/to/KernelPatch
#   make apk ANDROID_SDK=$HOME/Library/Android/sdk
#   make all KP_DIR=... ANDROID_SDK=...
#   make push            # 把 .kpm 推到设备
#   make push-apk        # 安装 APK

KPM_OUT := kpm/svc_monitor.kpm
APK_OUT := android/app/build/outputs/apk/debug/app-debug.apk

.PHONY: all kpm apk push push-apk clean clean-kpm clean-apk help

all: kpm apk

help:
	@echo "Targets:"
	@echo "  kpm        Build $(KPM_OUT)   (requires KP_DIR)"
	@echo "  apk        Build $(APK_OUT)   (requires ANDROID_SDK)"
	@echo "  all        kpm + apk"
	@echo "  push       adb push the .kpm to /sdcard/Download"
	@echo "  push-apk   adb install the debug APK"
	@echo "  clean      Clean kpm + android build outputs"

kpm:
	@if [ -z "$(KP_DIR)" ]; then \
	  echo "ERROR: KP_DIR is not set. e.g. make kpm KP_DIR=/abs/path/to/KernelPatch"; \
	  exit 1; \
	fi
	$(MAKE) -C kpm KP_DIR="$(abspath $(KP_DIR))"

apk:
	cd android && ./gradlew assembleDebug

push: kpm
	adb push $(KPM_OUT) /sdcard/Download/

push-apk: apk
	adb install -r $(APK_OUT)

clean: clean-kpm clean-apk

clean-kpm:
	$(MAKE) -C kpm clean

clean-apk:
	cd android && ./gradlew clean
