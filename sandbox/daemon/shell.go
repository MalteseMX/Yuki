package main

import (
	"bytes"
	"context"
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"time"
)

const (
	maxShellOutputBytes = 64 * 1024
	maxFileBytes        = 16 * 1024 * 1024
)

type ShellExecRequest struct {
	Command        string `json:"command"`
	Workdir        string `json:"workdir,omitempty"`
	TimeoutSeconds int    `json:"timeoutSeconds,omitempty"`
}

type ShellExecResponse struct {
	ExitCode int    `json:"exitCode"`
	Stdout   string `json:"stdout"`
	Stderr   string `json:"stderr"`
}

func runShellCommand(ctx context.Context, workspaceRoot string, req ShellExecRequest) (ShellExecResponse, error) {
	cmdText := strings.TrimSpace(req.Command)
	if cmdText == "" {
		return ShellExecResponse{}, errors.New("command must not be blank")
	}
	timeoutSec := req.TimeoutSeconds
	if timeoutSec <= 0 {
		timeoutSec = 60
	}
	if timeoutSec > 300 {
		timeoutSec = 300
	}

	dir, err := resolveSafeWorkspaceDir(workspaceRoot, req.Workdir)
	if err != nil {
		return ShellExecResponse{}, err
	}

	runCtx, cancel := context.WithTimeout(ctx, time.Duration(timeoutSec)*time.Second)
	defer cancel()

	var cmd *exec.Cmd
	if runtime.GOOS == "windows" {
		cmd = exec.CommandContext(runCtx, "cmd", "/C", cmdText)
	} else {
		cmd = exec.CommandContext(runCtx, "/bin/bash", "-lc", cmdText)
	}
	cmd.Dir = dir

	var stdoutBuf, stderrBuf cappedBuffer
	stdoutBuf.limit = maxShellOutputBytes
	stderrBuf.limit = maxShellOutputBytes
	cmd.Stdout = &stdoutBuf
	cmd.Stderr = &stderrBuf

	err = cmd.Run()
	exitCode := 0
	if err != nil {
		var exitErr *exec.ExitError
		if errors.As(err, &exitErr) {
			exitCode = exitErr.ExitCode()
		} else if errors.Is(runCtx.Err(), context.DeadlineExceeded) {
			exitCode = 124
			_, _ = stderrBuf.Write([]byte("\ncommand timed out"))
		} else {
			return ShellExecResponse{}, err
		}
	}
	return ShellExecResponse{
		ExitCode: exitCode,
		Stdout:   stdoutBuf.String(),
		Stderr:   stderrBuf.String(),
	}, nil
}

func resolveSafeWorkspaceDir(workspaceRoot string, requested string) (string, error) {
	realRoot, err := canonicalWorkspaceRoot(workspaceRoot, true)
	if err != nil {
		return "", err
	}
	if strings.TrimSpace(requested) == "" {
		return realRoot, nil
	}
	joined := requested
	if !filepath.IsAbs(joined) {
		joined = filepath.Join(realRoot, requested)
	}
	return verifyPathWithinRoot(realRoot, joined, "workdir must stay within workspace root")
}

func resolveSafeWorkspaceFile(workspaceRoot string, relPath string) (string, error) {
	realRoot, err := canonicalWorkspaceRoot(workspaceRoot, true)
	if err != nil {
		return "", err
	}
	trimmed := strings.TrimLeft(strings.TrimSpace(relPath), "/\\")
	if trimmed == "" {
		return "", errors.New("path must not be blank")
	}
	candidate := filepath.Join(realRoot, trimmed)
	return verifyPathWithinRoot(realRoot, candidate, "path escapes workspace root")
}

func canonicalWorkspaceRoot(workspaceRoot string, createIfMissing bool) (string, error) {
	root := strings.TrimSpace(workspaceRoot)
	if root == "" {
		root = "/workspace"
	}
	absRoot, err := filepath.Abs(root)
	if err != nil {
		return "", err
	}
	if createIfMissing {
		if err := os.MkdirAll(absRoot, 0o755); err != nil {
			return "", err
		}
	}
	realRoot, err := filepath.EvalSymlinks(absRoot)
	if err != nil {
		if os.IsNotExist(err) {
			return absRoot, nil
		}
		return "", err
	}
	return realRoot, nil
}

// verifyPathWithinRoot ensures both the lexical path and all resolved symlink components
// stay strictly inside realRoot, preventing symlink-based directory escapes.
func verifyPathWithinRoot(realRoot, candidate, escapeMsg string) (string, error) {
	cleanTarget, err := filepath.Abs(candidate)
	if err != nil {
		return "", err
	}
	if !isWithinRoot(realRoot, cleanTarget) {
		return "", errors.New(escapeMsg)
	}

	// Reject a target that is itself a symlink pointing outside (or anywhere via symlink write).
	if linfo, err := os.Lstat(cleanTarget); err == nil {
		if linfo.Mode()&os.ModeSymlink != 0 {
			resolved, evalErr := filepath.EvalSymlinks(cleanTarget)
			if evalErr != nil || !isWithinRoot(realRoot, resolved) {
				return "", errors.New(escapeMsg)
			}
			return resolved, nil
		}
		resolved, evalErr := filepath.EvalSymlinks(cleanTarget)
		if evalErr != nil || !isWithinRoot(realRoot, resolved) {
			return "", errors.New(escapeMsg)
		}
		return resolved, nil
	} else if !os.IsNotExist(err) {
		return "", err
	}

	// Target does not exist yet: walk upward to the nearest existing ancestor and resolve symlinks.
	ancestor := cleanTarget
	var tail []string
	for {
		parent := filepath.Dir(ancestor)
		if parent == ancestor {
			return "", errors.New(escapeMsg)
		}
		tail = append([]string{filepath.Base(ancestor)}, tail...)
		ancestor = parent

		if _, err := os.Lstat(ancestor); err == nil {
			resolvedAncestor, evalErr := filepath.EvalSymlinks(ancestor)
			if evalErr != nil || !isWithinRoot(realRoot, resolvedAncestor) {
				return "", errors.New(escapeMsg)
			}
			rebuilt := filepath.Join(append([]string{resolvedAncestor}, tail...)...)
			if !isWithinRoot(realRoot, rebuilt) {
				return "", errors.New(escapeMsg)
			}
			return rebuilt, nil
		} else if !os.IsNotExist(err) {
			return "", err
		}
	}
}

func isWithinRoot(root, target string) bool {
	rel, err := filepath.Rel(root, target)
	if err != nil {
		return false
	}
	if rel == "." {
		return true
	}
	return rel != ".." && !strings.HasPrefix(rel, ".."+string(filepath.Separator))
}

type cappedBuffer struct {
	buf   bytes.Buffer
	limit int
}

func (b *cappedBuffer) Write(p []byte) (int, error) {
	remaining := b.limit - b.buf.Len()
	if remaining > 0 {
		if len(p) <= remaining {
			_, _ = b.buf.Write(p)
		} else {
			_, _ = b.buf.Write(p[:remaining])
		}
	}
	return len(p), nil
}

func (b *cappedBuffer) String() string {
	return b.buf.String()
}
