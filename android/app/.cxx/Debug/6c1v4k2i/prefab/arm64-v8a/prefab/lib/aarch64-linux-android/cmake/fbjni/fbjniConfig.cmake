if(NOT TARGET fbjni::fbjni)
add_library(fbjni::fbjni SHARED IMPORTED)
set_target_properties(fbjni::fbjni PROPERTIES
    IMPORTED_LOCATION "C:/Users/Satish Sindhe/AppData/Local/Temp/facematch-gradle-validation/caches/8.13/transforms/94ad1ec574bb0e2f63cff6bc88ac4e4f/transformed/jetified-fbjni-0.7.0/prefab/modules/fbjni/libs/android.arm64-v8a/libfbjni.so"
    INTERFACE_INCLUDE_DIRECTORIES "C:/Users/Satish Sindhe/AppData/Local/Temp/facematch-gradle-validation/caches/8.13/transforms/94ad1ec574bb0e2f63cff6bc88ac4e4f/transformed/jetified-fbjni-0.7.0/prefab/modules/fbjni/include"
    INTERFACE_LINK_LIBRARIES ""
)
endif()

