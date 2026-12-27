cmake_minimum_required(VERSION 3.22.1)
project(guide_mnn_jni LANGUAGES C CXX)

set(MNN_SOURCE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/MNN")
set(MNN_LIBRARY "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libMNN.so")

if(NOT EXISTS "${MNN_SOURCE_ROOT}/transformers/llm/engine/include/llm/llm.hpp")
    message(FATAL_ERROR "Pinned Alibaba MNN source is missing. Clone Guide with submodules.")
endif()
if(NOT EXISTS "${MNN_LIBRARY}")
    message(FATAL_ERROR "MNN runtime library is missing. The CI runtime build must run before Gradle.")
endif()

add_library(MNN SHARED IMPORTED GLOBAL)
set_target_properties(MNN PROPERTIES IMPORTED_LOCATION "${MNN_LIBRARY}")

add_library(guide_mnn_jni SHARED guide_mnn_jni.cpp)
target_include_directories(guide_mnn_jni PRIVATE
    "${MNN_SOURCE_ROOT}/include"
    "${MNN_SOURCE_ROOT}/transformers/llm/engine/include"
    "${MNN_SOURCE_ROOT}/tools/cv/include"
)
target_compile_features(guide_mnn_jni PRIVATE cxx_std_17)
target_compile_options(guide_mnn_jni PRIVATE -O3 -fvisibility=hidden)
target_link_options(guide_mnn_jni PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(guide_mnn_jni PRIVATE MNN android log)