cmake_minimum_required(VERSION 3.22.1)
project(codeformer_mnn LANGUAGES C CXX)

include(FetchContent)

# Configure MNN with OpenCL + Vulkan GPU backends built into libMNN.so
set(MNN_BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(MNN_SEP_BUILD OFF CACHE BOOL "" FORCE)
set(MNN_OPENCL ON CACHE BOOL "" FORCE)
set(MNN_VULKAN ON CACHE BOOL "" FORCE)
set(MNN_VULKAN_IMAGE OFF CACHE BOOL "" FORCE)
set(MNN_USE_SYSTEM_LIB OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_FOR_ANDROID_COMMAND ON CACHE BOOL "" FORCE)
set(MNN_USE_LOGCAT ON CACHE BOOL "" FORCE)
set(MNN_ARM82 ON CACHE BOOL "" FORCE)
set(MNN_BUILD_CONVERTER OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_DEMO OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_TEST OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_BENCHMARK OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_QUANTOOLS OFF CACHE BOOL "" FORCE)
set(MNN_EVALUATION OFF CACHE BOOL "" FORCE)

FetchContent_Declare(
    MNN
    GIT_REPOSITORY https://github.com/alibaba/MNN.git
    GIT_TAG        3.6.2
    GIT_SHALLOW    TRUE
)

FetchContent_MakeAvailable(MNN)

add_library(codeformer_mnn SHARED
    mnn_codeformer_jni.cpp
)

target_include_directories(codeformer_mnn PRIVATE
    ${mnn_SOURCE_DIR}/include
)

find_library(log-lib log)
find_library(android-lib android)
find_library(jnigraphics-lib jnigraphics)

target_link_libraries(codeformer_mnn
    MNN
    ${log-lib}
    ${android-lib}
    ${jnigraphics-lib}
)
