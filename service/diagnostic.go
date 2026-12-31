package main

import (
	"bytes"
	"errors"
	"io"
	"os"
	"regexp"
	"strings"
)

// os/exec serializes writes when Stdout and Stderr share this writer. Keep
// only a bounded diagnostic, never a log history or a Go panic stack.
type diagnostic struct {
	resolverFile string
	line         []byte
	reason       string
	fatal        bool
}

const lineLimit = 4096

func (d *diagnostic) Write(p []byte) (int, error) {
	n := len(p)
	for len(p) > 0 && !d.fatal {
		part, rest, complete := bytes.Cut(p, []byte{'\n'})
		if len(part) > lineLimit {
			part = part[len(part)-lineLimit:]
		}
		if excess := len(d.line) + len(part) - lineLimit; excess > 0 {
			d.line = d.line[excess:]
		}
		d.line = append(d.line, part...)
		if complete {
			d.finishLine()
		}
		p = rest
	}
	return n, nil
}

func (d *diagnostic) finishLine() {
	s := strings.TrimSpace(string(d.line))
	d.line = d.line[:0]
	switch {
	case strings.HasPrefix(s, "panic:"), strings.HasPrefix(s, "fatal error:"), strings.HasPrefix(s, "Failed to start:"):
		d.fatal = true
	case s == "", strings.HasPrefix(s, "Xray "), strings.HasPrefix(s, "A unified platform"), strings.Contains(s, "[Info]"), strings.Contains(s, "[Debug]"):
		return
	}
	d.reason = s
}

var privateText = regexp.MustCompile(`(?i)\b[a-z][a-z0-9+.-]*://\S+|\b[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\b`)

// Xray may quote a rejected value in an otherwise useful error.
func maskSettings(text string, v any) string {
	switch x := v.(type) {
	case object:
		for key, val := range x {
			switch strings.ToLower(key) {
			case "id", "uuid", "password", "pass", "user", "email", "key", "privatekey", "publickey", "shortid", "token", "auth", "authorization", "cookie", "secret", "path":
				if secret, ok := val.(string); ok && secret != "" {
					text = strings.ReplaceAll(text, secret, "*")
				}
			}
			text = maskSettings(text, val)
		}
	case []any:
		for _, item := range x {
			text = maskSettings(text, item)
		}
	}
	return text
}

func (d *diagnostic) failure(exit error, profile Profile) error {
	d.finishLine()
	if d.resolverFile != "" && strings.Contains(d.reason, "resolvectl") {
		if f, err := os.Open(d.resolverFile); err == nil {
			data, err := io.ReadAll(io.LimitReader(f, lineLimit))
			f.Close()
			if detail := strings.TrimSpace(string(data)); err == nil && detail != "" {
				d.reason = "Failed to configure DNS on xrayt0: " + detail
			}
		}
	}
	reason := privateText.ReplaceAllString(d.reason, "[hidden]")
	for _, out := range profile.Outbounds {
		reason = maskSettings(reason, out)
	}
	reason = strings.Join(strings.Fields(reason), " ")
	if reason != "" {
		if len(reason) > 2048 {
			reason = "…" + strings.ToValidUTF8(reason[len(reason)-2048:], "")
		}
		if !d.fatal && exit != nil {
			return errors.New("Xray exited (" + exit.Error() + "). Last message: " + reason)
		}
		return errors.New("Xray: " + reason)
	}
	if exit != nil {
		return errors.New("Xray exited: " + exit.Error())
	}
	return errors.New("Xray stopped unexpectedly without an error message.")
}
