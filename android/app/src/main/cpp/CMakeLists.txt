cmake_minimum_required(VERSION 3.22.1)

project("l2c_fcr_hook")
set(CMAKE_CXX_STANDARD 23)

set(LIBREPODS_TARGET_ARCH "armv8" CACHE STRING "Target ARM64 microarchitecture (armv8 or armv9)")

if(LIBREPODS_TARGET_ARCH STREQUAL "armv9")
    message(STATUS "LibrePods native build: Pixel 11 ARMv9.2-A (PAC/BTI, O3, ThinLTO, 16KB)")
    set(ARCH_COMPILE_FLAGS
        -O3
        -march=armv9.2-a
        -mbranch-protection=standard
        -flto=thin
        -fvisibility=hidden
        -ffunction-sections
        -fdata-sections
    )
    set(ARCH_LINK_FLAGS
        -flto=thin
        -Wl,--strip-all
        -Wl,--gc-sections
        -Wl,-z,max-page-size=16384
    )
else()
    message(STATUS "LibrePods native build: Universal ARMv8-A (O2, 16KB)")
    set(ARCH_COMPILE_FLAGS
        -O2
        -march=armv8-a
        -fvisibility=hidden
        -ffunction-sections
        -fdata-sections
    )
    set(ARCH_LINK_FLAGS
        -Wl,--strip-all
        -Wl,--gc-sections
        -Wl,-z,max-page-size=16384
    )
endif()

add_library(hiddenapi SHARED
        hiddenapi.cpp
)

target_compile_options(hiddenapi PRIVATE ${ARCH_COMPILE_FLAGS})
target_link_options(hiddenapi PRIVATE ${ARCH_LINK_FLAGS})

target_link_libraries(hiddenapi
        android
        log
)


set(XPOSED_SRC_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../xposed/cpp)

add_library(fluoride_hooks SHARED
        fluoride_hooks.cpp

        xz/xz_crc32.c
        xz/xz_crc64.c
        xz/xz_sha256.c
        xz/xz_dec_stream.c
        xz/xz_dec_lzma2.c
        xz/xz_dec_bcj.c
)

target_include_directories(fluoride_hooks PRIVATE
        xz
)

target_compile_definitions(fluoride_hooks PRIVATE
        XZ_DEC_X86
        XZ_DEC_ARM
        XZ_DEC_ARMTHUMB
        XZ_DEC_ARM64
        XZ_DEC_ANY_CHECK
        XZ_USE_CRC64
        XZ_USE_SHA256
        XZ_DEC_CONCATENATED
)

target_compile_options(fluoride_hooks PRIVATE ${ARCH_COMPILE_FLAGS})
target_link_options(fluoride_hooks PRIVATE ${ARCH_LINK_FLAGS})

target_link_libraries(fluoride_hooks
        android
        log
)
