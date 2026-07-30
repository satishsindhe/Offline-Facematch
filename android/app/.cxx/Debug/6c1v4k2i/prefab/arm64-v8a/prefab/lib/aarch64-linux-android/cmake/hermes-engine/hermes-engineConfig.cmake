if(NOT TARGET hermes-engine::libhermes)
add_library(hermes-engine::libhermes SHARED IMPORTED)
set_target_properties(hermes-engine::libhermes PROPERTIES
    IMPORTED_LOCATION "C:/Users/Satish Sindhe/AppData/Local/Temp/facematch-gradle-validation/caches/8.13/transforms/285278afd7fd319e339b2b5c32db0a52/transformed/jetified-hermes-android-0.79.6-debug/prefab/modules/libhermes/libs/android.arm64-v8a/libhermes.so"
    INTERFACE_INCLUDE_DIRECTORIES "C:/Users/Satish Sindhe/AppData/Local/Temp/facematch-gradle-validation/caches/8.13/transforms/285278afd7fd319e339b2b5c32db0a52/transformed/jetified-hermes-android-0.79.6-debug/prefab/modules/libhermes/include"
    INTERFACE_LINK_LIBRARIES ""
)
endif()

