cmake_minimum_required(VERSION 3.22)
project(utterlane_crisp LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(UTTERLANE_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../..")
set(CRISP_SOURCE "${UTTERLANE_ROOT}/.native-cache/crispasr")
set(CRISP_PINS "${UTTERLANE_ROOT}/tools/crispasr-revisions.txt")
set(CRISP_PREPARED "${CRISP_SOURCE}/.utterlane-revisions")
if(NOT EXISTS "${CRISP_SOURCE}/src/parakeet.cpp" OR NOT EXISTS "${CRISP_PREPARED}")
    message(FATAL_ERROR "CrispASR sources are unprepared. Run python tools/prepare_native.py before building")
endif()
# A stale prepared checkout must not build an APK claiming the new runtime's identity.
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${CRISP_PINS}" "${CRISP_PREPARED}")
file(SHA256 "${CRISP_PINS}" CRISP_EXPECTED_SHA)
file(SHA256 "${CRISP_PREPARED}" CRISP_PREPARED_SHA)
if(NOT CRISP_EXPECTED_SHA STREQUAL CRISP_PREPARED_SHA)
    message(FATAL_ERROR "CrispASR source pins changed. Run python tools/prepare_native.py before building")
endif()
file(STRINGS "${CRISP_PINS}" CRISP_PIN_LINES LIMIT_COUNT 1)
set(CRISP_REVISION "${CRISP_PIN_LINES}")

# The generic session API owns model dispatch. Android still owns audio I/O and
# downloads; disabling optional codecs also keeps the build source-pinned.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_METAL OFF CACHE BOOL "" FORCE)
add_compile_definitions(GGML_MAX_NAME=128)
set(CRISPASR_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(CRISPASR_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(CRISPASR_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(CRISPASR_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(CRISPASR_OPUS OFF CACHE BOOL "" FORCE)
set(CRISPASR_AMR OFF CACHE BOOL "" FORCE)
set(CRISPASR_CURL OFF CACHE BOOL "" FORCE)
set(CRISPASR_NO_C2PA_NATIVE ON CACHE BOOL "" FORCE)
set(CRISPASR_MEL_BLAS OFF CACHE BOOL "" FORCE)
add_subdirectory("${CRISP_SOURCE}" "${CMAKE_BINARY_DIR}/crispasr" EXCLUDE_FROM_ALL)

# Android's debug configuration otherwise leaves ggml's CPU/quantization hot
# loops at -O0. Optimizing only the JNI target does not propagate to libraries;
# retain debug symbols, but use the same kernel optimization as release builds.
foreach(kernel ggml ggml-base ggml-cpu)
    target_compile_options(${kernel} PRIVATE -O3)
endforeach()

# The facade is the only target that includes or links CrispASR headers and
# symbols. JNI code consumes only utterlane_engine.h opaque handles.
add_library(utterlane_engine STATIC utterlane_engine.cpp)
target_include_directories(utterlane_engine PRIVATE
    "${CRISP_SOURCE}/src" "${CRISP_SOURCE}/include" "${CRISP_SOURCE}/ggml/src")
target_compile_options(utterlane_engine PRIVATE -O3 -fvisibility=hidden)
target_compile_definitions(utterlane_engine PRIVATE "UTTERLANE_ENGINE_UPSTREAM_REVISION=\"${CRISP_REVISION}\"")
target_link_libraries(utterlane_engine PRIVATE crispasr-lib)

add_library(utterlane_crisp SHARED crisp_jni.cpp crisp_session_jni.cpp)
target_include_directories(utterlane_crisp PRIVATE "${CMAKE_CURRENT_LIST_DIR}")
target_compile_options(utterlane_crisp PRIVATE -O3 -fvisibility=hidden)
target_link_libraries(utterlane_crisp PRIVATE utterlane_engine log)

add_library(utterlane_whistle SHARED
    whistle/whistle_jni.cpp
    whistle/engine/src/nd_cact.c
    whistle/engine/src/nd_quant.c
    whistle/engine/src/nd_tokenizer.c
    whistle/engine/src/nd_whistle.c)
set_target_properties(utterlane_whistle PROPERTIES C_STANDARD 99 C_STANDARD_REQUIRED ON C_EXTENSIONS OFF)
target_include_directories(utterlane_whistle PRIVATE whistle/engine/include)
target_compile_options(utterlane_whistle PRIVATE -O3 -fvisibility=hidden)
target_link_libraries(utterlane_whistle PRIVATE m)

if(DEFINED UTTERLANE_ASSISTANT_RUNTIME_DIR AND ANDROID_ABI STREQUAL "arm64-v8a")
    add_library(utterlane_assistant SHARED assistant_jni.cpp)
    target_include_directories(utterlane_assistant PRIVATE "${UTTERLANE_ASSISTANT_RUNTIME_DIR}")
    target_compile_options(utterlane_assistant PRIVATE -O2 -fvisibility=hidden)
    target_link_options(utterlane_assistant PRIVATE "-Wl,--exclude-libs,ALL")
    target_link_libraries(utterlane_assistant PRIVATE "${UTTERLANE_ASSISTANT_RUNTIME_DIR}/libcactus.a" log android dl m atomic)
endif()
