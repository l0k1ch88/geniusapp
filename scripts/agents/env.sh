# env.sh - this machine's Android toolchain (sourced by common.sh and gate.sh).
# Each value is set only if it is not already set AND the folder exists, so CI and other machines are unaffected.
# Paths come from HANDOFF.md: keep everything on D: (C: is almost full).
_set_if_dir() { if [[ -z ${!1:-} && -d $2 ]]; then export "$1=$2"; fi; }
_set_if_dir JAVA_HOME        "C:/Program Files/Java/jdk-17"
_set_if_dir ANDROID_HOME     "D:/Android/Sdk"
_set_if_dir GRADLE_USER_HOME "D:/Android/gradle-home"
_set_if_dir ANDROID_AVD_HOME "D:/Android/avd"
# A real phone is often plugged in: instrumented tests must always target the emulator.
export ANDROID_SERIAL=${ANDROID_SERIAL:-emulator-5554}
