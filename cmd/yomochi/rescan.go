package main

import (
	"context"
	"errors"
	"os"
	"os/exec"
	"strconv"
	"time"
)

// How long to wait for Nickel to finish importing before answering anyway.
const importWait = 20 * time.Second

// NickelDBus (https://github.com/shermp/NickelDBus) installs qndb, which can
// ask Nickel (Kobo's UI) to import books and show toasts.
func qndb() string {
	for _, p := range []string{"/usr/bin/qndb", "/usr/local/bin/qndb"} {
		if _, err := os.Stat(p); err == nil {
			return p
		}
	}
	return ""
}

// rescanLibrary makes Nickel import newly added books. It returns the
// method used; "none" means the user has to start the import on the Kobo
// (NickelMenu's "Import new books", or a restart). done
// reports whether Nickel said it finished; if it didn't within importWait,
// the import was still started.
//
// There is deliberately no fallback that fakes USB plug events through
// /tmp/nickel-hardware-status: on current firmware it doesn't import
// anything and can leave Nickel ignoring a real USB connection.
func rescanLibrary(mode string) (method string, done bool, err error) {
	if mode == "off" {
		return "off", false, nil
	}
	if q := qndb(); q != "" {
		// Not pfmRescanBooksFull: that imitates a USB connect/disconnect,
		// which also starts a Kobo sync.
		// qndb listens for the signal before it starts the import.
		ctx, cancel := context.WithTimeout(context.Background(), importWait+5*time.Second)
		defer cancel()
		start := time.Now()
		err := exec.CommandContext(ctx, q, "-s", "pfmDoneProcessing", "-t", strconv.Itoa(int(importWait.Milliseconds())),
			"-m", "pfmRescanBooks").Run()
		if err != nil && time.Since(start) >= importWait {
			return "qndb", false, nil // started, but no word that it finished
		}
		return "qndb", err == nil, err
	}
	return "none", false, errors.New("NickelDBus not installed")
}

// toast shows a short message on the Kobo screen, if NickelDBus is installed.
func toast(msg string) {
	if q := qndb(); q != "" {
		exec.Command(q, "-m", "mwcToast", "2000", msg).Start()
	}
}
