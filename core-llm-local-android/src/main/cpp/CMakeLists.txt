# Phase 2 / Phase B: builds llama.cpp (pinned by scripts/fetch-llama-cpp.sh) as shared libraries.
# Phase 2 / Phase C: adds the dca_llama_jni shim (llama_jni.cpp) that LlamaCppBackend.kt loads via
# System.loadLibrary. CPU always; Vulkan on Android when DCA_ENABLE_VULKAN is ON (Phase D, compiled
# only; shaders compiled on the device by Shaderc since llama.cpp v1.2.0). OpenCL is deferred (see docs/AUDIT_2026-09-05.md, 2026-10-08d).
cmake_minimum_required(VERSION 3.22.1)
project(dca_llama LANGUAGES C CXX)

set(LLAMA_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../third_party/llama.cpp")
if(NOT EXISTS "${LLAMA_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp missing at ${LLAMA_DIR}; run core-llm-local-android/scripts/fetch-llama-cpp.sh")
endif()

option(DCA_ENABLE_VULKAN "Build llama.cpp's Vulkan backend (Android only)" ON)

if(ANDROID AND DCA_ENABLE_VULKAN)
    # The NDK ships libvulkan.so and vulkan.h, but not vulkan.hpp, which ggml-vulkan needs; it is
    # fetched (pinned) by scripts/fetch-llama-cpp.sh. From llama.cpp v1.2.0 ggml-vulkan compiles
    # its shaders at runtime with Shaderc, which its own CMake downloads (SHA-256 pinned) and
    # builds with this toolchain, so glslc and a separate SPIRV-Headers install are no longer used.
    set(DCA_THIRD_PARTY "${CMAKE_CURRENT_LIST_DIR}/../../../third_party")
    set(DCA_VULKAN_HEADERS "${DCA_THIRD_PARTY}/Vulkan-Headers")
    if(NOT EXISTS "${DCA_VULKAN_HEADERS}/include/vulkan/vulkan.hpp")
        message(FATAL_ERROR "Vulkan-Headers missing; run core-llm-local-android/scripts/fetch-llama-cpp.sh")
    endif()
    set(Vulkan_INCLUDE_DIR "${DCA_VULKAN_HEADERS}/include" CACHE PATH "" FORCE)
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
endif()

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

add_subdirectory("${LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama.cpp")

add_library(dca_llama_jni SHARED llama_jni.cpp)
target_link_libraries(dca_llama_jni PRIVATE llama)
if(ANDROID)
    find_library(log-lib log)
    target_link_libraries(dca_llama_jni PRIVATE ${log-lib})
else()
    # Host (non-Android) build, used only by scripts/host-smoke-test.sh.
    find_package(JNI REQUIRED)
    target_include_directories(dca_llama_jni PRIVATE ${JNI_INCLUDE_DIRS})
endif()
set_target_properties(dca_llama_jni PROPERTIES CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)
