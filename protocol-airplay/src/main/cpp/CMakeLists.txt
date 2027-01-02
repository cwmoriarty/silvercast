cmake_minimum_required(VERSION 3.22.1)
project(silvercast_airplay C CXX)

set(CMAKE_C_STANDARD 17)
set(CMAKE_CXX_STANDARD 17)

set(UXPLAY_LIB ${CMAKE_CURRENT_SOURCE_DIR}/third_party/UxPlay/lib)
set(PLIST_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/third_party/libplist)
set(PLIST_SRC ${PLIST_ROOT}/src)
set(PLIST_CNARY ${PLIST_ROOT}/libcnary)

# ---------- OpenSSL (built from source via openssl-cmake for Android NDK) ----------
set(BUILD_OPENSSL ON CACHE BOOL "" FORCE)
set(OPENSSL_USE_STATIC_LIBS ON CACHE BOOL "" FORCE)
set(OPENSSL_BUILD_VERSION "3.4.4" CACHE STRING "" FORCE)
set(CROSS_ANDROID ON CACHE BOOL "" FORCE)
string(REGEX MATCH "[0-9]+" AIRPLAY_ANDROID_API "${ANDROID_PLATFORM}")
set(OPENSSL_PARAMS "-D__ANDROID_API__=${AIRPLAY_ANDROID_API}" CACHE STRING "" FORCE)
set(FORWARD_ANDROID_NDK_ROOT "${ANDROID_NDK}" CACHE STRING "" FORCE)
add_subdirectory(third_party/openssl-cmake)

# ---------- libplist (static C library) ----------
add_library(plist STATIC
    ${PLIST_SRC}/base64.c
    ${PLIST_SRC}/bplist.c
    ${PLIST_SRC}/bytearray.c
    ${PLIST_SRC}/common.c
    ${PLIST_SRC}/hashtable.c
    ${PLIST_SRC}/jplist.c
    ${PLIST_SRC}/jsmn.c
    ${PLIST_SRC}/oplist.c
    ${PLIST_SRC}/out-default.c
    ${PLIST_SRC}/out-limd.c
    ${PLIST_SRC}/out-plutil.c
    ${PLIST_SRC}/plist.c
    ${PLIST_SRC}/ptrarray.c
    ${PLIST_SRC}/time64.c
    ${PLIST_SRC}/xplist.c
    ${PLIST_CNARY}/cnary.c
    ${PLIST_CNARY}/node.c
    ${PLIST_CNARY}/node_list.c
)
target_include_directories(plist
    PUBLIC ${PLIST_ROOT}/include
    PRIVATE ${PLIST_SRC} ${PLIST_CNARY}/include
)
target_compile_definitions(plist PRIVATE
    _GNU_SOURCE
    HAVE_STRNDUP
    PACKAGE_VERSION="2.6.0"
)

# ---------- llhttp (embedded in UxPlay) ----------
add_library(llhttp STATIC
    ${UXPLAY_LIB}/llhttp/api.c
    ${UXPLAY_LIB}/llhttp/http.c
    ${UXPLAY_LIB}/llhttp/llhttp.c
)
target_include_directories(llhttp PUBLIC ${UXPLAY_LIB}/llhttp)

# ---------- playfair & fairplay_v2 (embedded in UxPlay) ----------
add_library(playfair STATIC
    ${UXPLAY_LIB}/playfair/hand_garble.c
    ${UXPLAY_LIB}/playfair/modified_md5.c
    ${UXPLAY_LIB}/playfair/omg_hax.c
    ${UXPLAY_LIB}/playfair/playfair.c
    ${UXPLAY_LIB}/playfair/sap_hash.c
)
target_include_directories(playfair PUBLIC ${UXPLAY_LIB}/playfair)

add_library(fairplay_v2 STATIC
    ${UXPLAY_LIB}/fairplay_v2/fairplay_v2.c
)
target_include_directories(fairplay_v2 PUBLIC ${UXPLAY_LIB}/fairplay_v2)
target_link_libraries(fairplay_v2 PRIVATE crypto)

# ---------- UxPlay core (Android dnssd shim) ----------
add_library(uxplay_core STATIC
    ${UXPLAY_LIB}/airplay_video.c
    ${UXPLAY_LIB}/byteutils.c
    ${UXPLAY_LIB}/compat.c
    ${UXPLAY_LIB}/crypto.c
    ${UXPLAY_LIB}/dnssd.c
    ${UXPLAY_LIB}/fairplay_playfair.c
    ${UXPLAY_LIB}/http_request.c
    ${UXPLAY_LIB}/http_response.c
    ${UXPLAY_LIB}/httpd.c
    ${UXPLAY_LIB}/logger.c
    ${UXPLAY_LIB}/mirror_buffer.c
    ${UXPLAY_LIB}/netutils.c
    ${UXPLAY_LIB}/pairing.c
    ${UXPLAY_LIB}/raop.c
    ${UXPLAY_LIB}/raop_buffer.c
    ${UXPLAY_LIB}/raop_ntp.c
    ${UXPLAY_LIB}/raop_rtp.c
    ${UXPLAY_LIB}/raop_rtp_mirror.c
    ${UXPLAY_LIB}/sdp.c
    ${UXPLAY_LIB}/srp.c
    ${UXPLAY_LIB}/utils.c
    ${CMAKE_CURRENT_SOURCE_DIR}/android_dnssd_shim.c
)
target_include_directories(uxplay_core PUBLIC ${UXPLAY_LIB})
target_compile_definitions(uxplay_core PRIVATE
    STANDALONE
    TARGET_POSIX
    _LINUX
    NOHOLD
    PLIST_210
    PLIST_230
)
target_link_libraries(uxplay_core PUBLIC
    plist
    llhttp
    playfair
    fairplay_v2
    crypto
    ssl
)

# ---------- JNI shared library (with MIT ALAC decoder & 16 KB Android 15 page alignment) ----------
add_library(uxplay_jni SHARED
    ${CMAKE_CURRENT_SOURCE_DIR}/uxplay_jni.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/alac/alac.c
)
target_include_directories(uxplay_jni PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/alac
)
target_link_options(uxplay_jni PRIVATE
    "-Wl,-z,max-page-size=16384"
)
target_link_libraries(uxplay_jni PRIVATE
    uxplay_core
    log
)
