cmake_minimum_required(VERSION 3.22.1)

project(concorde_engine VERSION 1.0.0 LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Route W^X PIE executable shims into the same jniLibs output folder as shared libraries
# so Android Gradle Plugin packages libconcorde_bootstrap.so and libconcorde_sud.so into
# lib/<abi>/ where PackageManager extracts them with 0755 (r-x) execution permissions.
if(DEFINED CMAKE_LIBRARY_OUTPUT_DIRECTORY AND NOT "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}" STREQUAL "")
    set(CMAKE_RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}")
endif()

set(CONCORDE_COMMON_WARNINGS
    -Wall
    -Wextra
    -Wno-unused-function
)

# ------------------------------------------------------------------------------
# 1. Android 10-16 W^X jniLibs PIE Executable Shim: libconcorde_bootstrap.so
# ------------------------------------------------------------------------------
add_executable(concorde_bootstrap
    shims/concorde_bootstrap_main.cpp
)

target_include_directories(concorde_bootstrap PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(concorde_bootstrap PRIVATE
    ${CONCORDE_COMMON_WARNINGS}
)

set_target_properties(concorde_bootstrap PROPERTIES
    PREFIX ""
    OUTPUT_NAME "libconcorde_bootstrap.so"
    SUFFIX ""
    POSITION_INDEPENDENT_CODE ON
)

if(DEFINED CMAKE_LIBRARY_OUTPUT_DIRECTORY AND NOT "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}" STREQUAL "")
    set_target_properties(concorde_bootstrap PROPERTIES
        RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
    )
endif()

# ------------------------------------------------------------------------------
# 2. Android 10-16 W^X jniLibs PIE Executable Shim: libconcorde_sud.so
# ------------------------------------------------------------------------------
add_executable(concorde_sud
    shims/concorde_sud_main.cpp
)

target_include_directories(concorde_sud PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(concorde_sud PRIVATE
    ${CONCORDE_COMMON_WARNINGS}
)

set_target_properties(concorde_sud PROPERTIES
    PREFIX ""
    OUTPUT_NAME "libconcorde_sud.so"
    SUFFIX ""
    POSITION_INDEPENDENT_CODE ON
)

if(DEFINED CMAKE_LIBRARY_OUTPUT_DIRECTORY AND NOT "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}" STREQUAL "")
    set_target_properties(concorde_sud PROPERTIES
        RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
    )
endif()

# ------------------------------------------------------------------------------
# 2.5 Android 9-16 W^X PIE Executable Shim: libconcorde_binder.so
# ------------------------------------------------------------------------------
add_executable(concorde_binder
    shims/concorde_binder_main.cpp
)

target_include_directories(concorde_binder PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(concorde_binder PRIVATE
    ${CONCORDE_COMMON_WARNINGS}
)

set_target_properties(concorde_binder PROPERTIES
    PREFIX ""
    OUTPUT_NAME "libconcorde_binder.so"
    SUFFIX ""
    POSITION_INDEPENDENT_CODE ON
)

if(DEFINED CMAKE_LIBRARY_OUTPUT_DIRECTORY AND NOT "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}" STREQUAL "")
    set_target_properties(concorde_binder PROPERTIES
        RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
    )
endif()

# ------------------------------------------------------------------------------
# 2.6 Android 9-16 W^X PIE Executable Shim: libconcorde_hwc.so
# ------------------------------------------------------------------------------
add_executable(concorde_hwc
    shims/concorde_hwc_main.cpp
)

target_include_directories(concorde_hwc PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(concorde_hwc PRIVATE
    ${CONCORDE_COMMON_WARNINGS}
)

set_target_properties(concorde_hwc PROPERTIES
    PREFIX ""
    OUTPUT_NAME "libconcorde_hwc.so"
    SUFFIX ""
    POSITION_INDEPENDENT_CODE ON
)

if(DEFINED CMAKE_LIBRARY_OUTPUT_DIRECTORY AND NOT "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}" STREQUAL "")
    set_target_properties(concorde_hwc PROPERTIES
        RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
    )
endif()

# ------------------------------------------------------------------------------
# 3. Primary JNI Virtualization & Compositor Library: libconcorde_engine.so
# ------------------------------------------------------------------------------
add_library(concorde_engine SHARED
    concorde_jni.cpp
    container_supervisor.cpp
    surface_compositor.cpp
    ipc_bridge.cpp
)

target_include_directories(concorde_engine PUBLIC
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(concorde_engine PRIVATE
    ${CONCORDE_COMMON_WARNINGS}
)

# Ensure AGP ninja invocations targeting concorde_engine always build all W^X shims.
add_dependencies(concorde_engine
    concorde_bootstrap
    concorde_sud
    concorde_binder
    concorde_hwc
)

if(ANDROID)
    target_link_libraries(concorde_bootstrap PRIVATE log)
    target_link_libraries(concorde_sud PRIVATE log)
    target_link_libraries(concorde_binder PRIVATE log)
    target_link_libraries(concorde_hwc PRIVATE log)
    target_link_libraries(concorde_engine PRIVATE
        android
        log
        EGL
        GLESv2
    )

    # 16KB page-size alignment compliance for Android 15 / 16 (OxygenOS 16 flagships)
    target_link_options(concorde_bootstrap PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_options(concorde_sud PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_options(concorde_binder PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_options(concorde_hwc PRIVATE "-Wl,-z,max-page-size=16384")
    target_link_options(concorde_engine PRIVATE "-Wl,-z,max-page-size=16384")
else()
    find_package(Threads REQUIRED)
    target_link_libraries(concorde_bootstrap PRIVATE Threads::Threads)
    target_link_libraries(concorde_sud PRIVATE Threads::Threads)
    target_link_libraries(concorde_binder PRIVATE Threads::Threads)
    target_link_libraries(concorde_hwc PRIVATE Threads::Threads)
    target_link_libraries(concorde_engine PRIVATE Threads::Threads)
endif()

# ------------------------------------------------------------------------------
# 4. Vendored Wayondroid Rootless Android 13+ Engine (GPL-3.0 / tawcroot MIT)
#    Builds: libvine_runtime.so, libvine_helper.so, libvine_wl.so,
#            libvine_lmkd.so, libvine_pulse.so, libvine_hal_service.so,
#            libvine_gralloc.so, libvine_vold_shim.so
# ------------------------------------------------------------------------------
if(ANDROID AND EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/wayondroid/cpp/CMakeLists.txt")
    add_subdirectory(
        "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/wayondroid/cpp"
        "${CMAKE_CURRENT_BINARY_DIR}/wayondroid_build"
    )
    add_dependencies(concorde_engine
        vine_runtime
        vine_helper
        vine_wl
        vine_lmkd
        vine_pulse
        vine_hal_service
        vine_gralloc
        vine_vold_shim
    )
endif()
