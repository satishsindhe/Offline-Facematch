cmake_minimum_required(VERSION 3.13)
project(appmodules)

set(PACKAGE_NAME "com.facematchapp")

# RN's standard New Architecture application setup. The explicit C++ runtime
# link works around Windows/NDK installations where clang++ does not add it to
# CMAKE_CXX_IMPLICIT_LINK_LIBRARIES during toolchain probing.
include("${REACT_ANDROID_DIR}/cmake-utils/ReactNative-application.cmake")

if(TARGET ${CMAKE_PROJECT_NAME})
    target_link_libraries(${CMAKE_PROJECT_NAME} c++_shared)
    target_link_options(${CMAKE_PROJECT_NAME} PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,common-page-size=16384"
    )
endif()
