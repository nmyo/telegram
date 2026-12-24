cmake_minimum_required(VERSION 3.22)
project(NerogramJNI LANGUAGES C CXX)

# Reuse TDLib's JSON Java bridge, package name, static target and strip step.
set(TD_ANDROID_JSON_JAVA ON CACHE BOOL "Build JsonClient JNI")
add_subdirectory("${TD_SOURCE}/example/android" android)
# Set both the file name and ELF SONAME, not just the packaging name.
set_target_properties(tdjni PROPERTIES OUTPUT_NAME tdjni)
target_link_options(tdjni PRIVATE "-Wl,-z,max-page-size=16384")
