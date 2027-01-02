cmake_minimum_required(VERSION 3.22.1)
project(tinyasr_jni)

add_library(tinyasr_jni SHARED tinyasr_jni.cpp)
target_compile_features(tinyasr_jni PRIVATE cxx_std_17)
# TinyASR 上游以 git submodule 掛在 repo 根 ref/tinyasr（釘版），header 直接指 submodule，不複製
get_filename_component(REPO_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../../../.. ABSOLUTE)
target_include_directories(tinyasr_jni PRIVATE ${REPO_ROOT}/ref/tinyasr/include)

# 真 TinyASR staticlib（tools/build-tinyasr-android.ps1 產出，不進 git）。
# 沒有時用 stub，App 照常編譯，執行時 ASR 會明確回報未建置。
set(TINYASR_PREBUILT ${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}/libtinyasr.a)
if(EXISTS ${TINYASR_PREBUILT})
    add_library(tinyasr STATIC IMPORTED)
    set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION ${TINYASR_PREBUILT})
    target_link_libraries(tinyasr_jni tinyasr)
    message(STATUS "TinyASR: linking prebuilt ${TINYASR_PREBUILT}")
else()
    target_compile_definitions(tinyasr_jni PRIVATE TINYASR_STUB)
    message(WARNING "TinyASR: prebuilt not found, building stub")
endif()

find_library(log-lib log)
target_link_libraries(tinyasr_jni ${log-lib} m dl)
