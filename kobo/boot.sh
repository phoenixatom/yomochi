#!/bin/sh
# Started by udev at boot and whenever WiFi comes up. Detaches immediately so
# udev isn't kept waiting; waits for the user storage to be mounted, then
# starts the agent (a no-op if it's already running).
#
# Uninstall: create a folder (or file) named "yomochi-uninstall" at the top of
# the Kobo drive and restart the Kobo. Yomochi removes itself and the marker.

# Prefix for all paths; only set when testing on another machine.
R=${YOMOCHI_ROOT:-}

(
	i=0
	while [ ! -e "$R/mnt/onboard/.kobo/version" ] && [ $i -lt 120 ]; do
		sleep 1
		i=$((i + 1))
	done

	# Yomochi used to be called EzKobo: replace it, and keep its settings, PIN
	# and link code. Its own boot script may be starting it at the same time,
	# so its program goes first, then anything that's running already.
	old="$R/mnt/onboard/.adds/ezkobo"
	new="$R/mnt/onboard/.adds/yomochi"
	if [ -e "$R/usr/local/ezkobo" ]; then
		rm -rf "$R/usr/local/ezkobo"
		rm -f "$R/etc/udev/rules.d/99-ezkobo.rules" "$R/mnt/onboard/.adds/nm/ezkobo"
		for try in 1 2 3; do
			for p in /proc/[0-9]*; do
				case "$(readlink "$p/exe" 2>/dev/null)" in
				"$R/usr/local/ezkobo/ezkobo"*) kill "${p#/proc/}" ;;
				esac
			done
			sleep 1
		done
	fi
	if [ -d "$old" ]; then
		if [ ! -e "$new" ]; then
			mv "$old" "$new"
			mv "$new/ezkobo.log" "$new/yomochi.log"
		fi
		rm -f "$old/ezkobo.log"
		rmdir "$old" # only if nothing else is left
	fi

	log="$R/mnt/onboard/.adds/yomochi/yomochi.log"
	mkdir -p "${log%/*}"
	echo "$(date '+%Y/%m/%d %H:%M:%S') boot.sh: triggered (${ACTION:-?} ${KERNEL:-?})" >>"$log"

	if [ -e "$R/mnt/onboard/yomochi-uninstall" ]; then
		"$R/usr/local/yomochi/yomochi" stop
		rm -f "$R/etc/udev/rules.d/99-yomochi.rules" "$R/mnt/onboard/.adds/nm/yomochi"
		rm -rf "$R/mnt/onboard/yomochi-uninstall" "$R/usr/local/yomochi"
		exit 0
	fi

	exec "$R/usr/local/yomochi/yomochi" start
) </dev/null >/dev/null 2>&1 &
