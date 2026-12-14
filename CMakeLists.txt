cmake_minimum_required(VERSION 3.21)
project(alibi LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)
set(CMAKE_AUTORCC ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

# Widgets and PrintSupport are for the system print dialog, which is why the
# app runs a QApplication rather than a QGuiApplication.
find_package(Qt6 REQUIRED COMPONENTS
  Core Gui Concurrent Network Widgets PrintSupport Qml Quick QuickControls2 DBus Test GuiPrivate)
# Folio's Theme asks fontconfig which font Omarchy's monospace is.
find_package(PkgConfig REQUIRED)
pkg_check_modules(FONTCONFIG REQUIRED IMPORTED_TARGET fontconfig)

# Everything but main.cpp, shared by the app and the tests, so each source
# compiles once and a new file in src/ needs no line here.
file(GLOB alibi_sources CONFIGURE_DEPENDS src/*.cpp src/*.h)
list(REMOVE_ITEM alibi_sources ${CMAKE_SOURCE_DIR}/src/main.cpp)
add_library(alibi_core STATIC ${alibi_sources})
target_include_directories(alibi_core PUBLIC src)
target_link_libraries(alibi_core PUBLIC
  Qt6::Core Qt6::Gui Qt6::Concurrent Qt6::Network Qt6::Widgets Qt6::PrintSupport
  Qt6::Qml Qt6::Quick Qt6::QuickControls2 Qt6::DBus PkgConfig::FONTCONFIG)
target_compile_options(alibi_core PUBLIC -Wall -Wextra)

add_executable(alibi src/main.cpp src/resources.qrc)
target_link_libraries(alibi PRIVATE alibi_core)

# The tests read the QML they drive straight from src/.
enable_testing()
add_executable(alibi_tests tests/alibi_tests.cpp)
target_link_libraries(alibi_tests PRIVATE alibi_core Qt6::Test Qt6::GuiPrivate)
add_test(NAME alibi_tests COMMAND alibi_tests)
# An empty platform theme keeps tests independent of the host desktop theme.
set_tests_properties(alibi_tests PROPERTIES
  ENVIRONMENT "QT_QPA_PLATFORM=offscreen;QT_QPA_PLATFORMTHEME=")

# Alibi's own tests (the vault, sync, and the window with a vault in it),
# apart from Omawrite's so upstream changes to those merge cleanly.
add_executable(vault_tests tests/vault_tests.cpp)
target_link_libraries(vault_tests PRIVATE alibi_core Qt6::Test Qt6::Network)
add_test(NAME vault_tests COMMAND vault_tests)
set_tests_properties(vault_tests PROPERTIES
  ENVIRONMENT "QT_QPA_PLATFORM=offscreen;QT_QPA_PLATFORMTHEME=")

# `cmake --install build --prefix ~/.local` puts Alibi in the launcher.
include(GNUInstallDirs)
install(TARGETS alibi RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES pkgbuild/alibi.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)
install(FILES pkgbuild/alibi.svg DESTINATION ${CMAKE_INSTALL_DATADIR}/icons/hicolor/scalable/apps)
