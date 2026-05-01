KERNEL_DIR ?= $(KP_DIR)/kernel
SDK_DIR ?= $(ANDROID_HOME)
ifeq ($(strip $(SDK_DIR)),)
SDK_DIR := $(ANDROID_SDK_ROOT)
endif
NDK_VERSION ?= 27.0.12077973
NDK_DIR ?= $(SDK_DIR)/ndk/$(NDK_VERSION)
HOST_OS := $(shell uname -s 2>/dev/null)
HOST_ARCH := $(shell uname -m 2>/dev/null)
ifeq ($(HOST_OS),Darwin)
  ifeq ($(HOST_ARCH),arm64)
    NDK_HOST_TAG ?= darwin-arm64
  else
    NDK_HOST_TAG ?= darwin-x86_64
  endif
else ifeq ($(findstring MINGW,$(HOST_OS)),MINGW)
  NDK_HOST_TAG ?= windows-x86_64
else ifeq ($(findstring MSYS,$(HOST_OS)),MSYS)
  NDK_HOST_TAG ?= windows-x86_64
else ifeq ($(findstring CYGWIN,$(HOST_OS)),CYGWIN)
  NDK_HOST_TAG ?= windows-x86_64
else
  NDK_HOST_TAG ?= linux-x86_64
endif
TOOLCHAIN ?= $(NDK_DIR)/toolchains/llvm/prebuilt/$(NDK_HOST_TAG)/bin
CROSS_COMPILE ?= aarch64-linux-gnu-
CLANG ?= $(TOOLCHAIN)/aarch64-linux-android21-clang

CC ?= $(CROSS_COMPILE)gcc
LD ?= $(CROSS_COMPILE)ld

CC_MACHINE := $(shell $(CC) -dumpmachine 2>/dev/null)
ifneq ($(findstring linux-android,$(CC_MACHINE)),linux-android)
CC := $(CLANG)
LD := $(CC)
endif

INCLUDE = -I$(KERNEL_DIR)/include \
          -I$(KERNEL_DIR)/patch/include \
          -I$(KERNEL_DIR)/linux/include \
          -I$(KERNEL_DIR)/linux/include/uapi \
          -I$(KERNEL_DIR)/linux/arch/arm64/include \
          -I$(KERNEL_DIR)/linux/tools/arch/arm64/include \
          -I$(KERNEL_DIR)/linux/arch/arm64/include/uapi

CFLAGS = -Wall -O2 -fno-pic -fno-stack-protector \
         -nostdlib -nostdinc -ffreestanding \
         -fno-builtin \
         -fno-builtin-memset -fno-builtin-memcpy -fno-builtin-memmove -fno-builtin-memcmp \
         -mgeneral-regs-only \
         $(INCLUDE)

LDFLAGS = -r

TARGET = svc_monitor.kpm

all: $(TARGET)

$(TARGET): src/svc_monitor.c
	$(CC) $(CFLAGS) -c $< -o svc_monitor.o
	$(LD) -nostdlib $(LDFLAGS) svc_monitor.o -o $@
	rm -f svc_monitor.o

clean:
	rm -f $(TARGET) svc_monitor.o

.PHONY: all clean
