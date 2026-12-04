#!/system/bin/sh
# SukiSU late_start service. Keep the privileged supervisor separate from radio callbacks.
MODDIR=${0%/*}
cd "$MODDIR" || exit 1
umask 077
if [ "$1" != locked ]; then
    exec /data/adb/ksu/bin/busybox flock -n daemon.lock /system/bin/sh "$MODDIR/service.sh" locked
fi
while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 5; done
pkg=io.github.xearbudsd
component=$pkg/.Monitor
while [ ! -e disable ] && [ ! -e remove ]; do
    if [ "$(settings get global bluetooth_on)" = 1 ] &&
       [ "$(am get-started-user-state 0)" = RUNNING_UNLOCKED ] && pm path --user 0 "$pkg" | grep -q '^package:'; then
        if ! dumpsys activity services "$component" | grep -q 'isForeground=true'; then
            am start-foreground-service --user 0 -n "$component" >/dev/null
        fi
    fi
    sleep 60
done
am stopservice --user 0 -n "$component" >/dev/null
