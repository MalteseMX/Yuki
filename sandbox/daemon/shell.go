package main

import (
	"bytes"
	"context"
	"errors"
	"fmt"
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
	root := strings.TrimSpace(workspaceRoot)
	if root == "" {
		root = "/workspace"
	}
	absRoot, err := filepath.Abs(root)
	if err != nil {
		return "", err
	}
	_ = os.MkdirAll(absRoot, 0o755)
	if strings.TrimSpace(requested) == "" {
		return absRoot, nil
	}
	joined := requested
	if !filepath.IsAbs(joined) {
		joined = filepath.Join(absRoot, requested)
	}
	cleanTarget, err := filepath.Abs(joined)
	if err != nil {
		return "", err
	}
	rel, err := filepath.Rel(absRoot, cleanTarget)
	if err != nil || strings.HasPrefix(rel, "..") {
		return "", fmt.Errorf("workdir must stay within %s", absRoot)
	}
	return cleanTarget, nil
}

func resolveSafeWorkspaceFile(workspaceRoot string, relPath string) (string, error) {
	root := strings.TrimSpace(workspaceRoot)
	if root == "" {
		root = "/workspace"
	}
	absRoot, err := filepath.Abs(root)
	if err != nil {
		return "", err
	}
	trimmed := strings.TrimLeft(strings.TrimSpace(relPath), "/\\")
	if trimmed == "" {
		return "", errors.New("path must not be blank")
	}
	cleanTarget, err := filepath.Abs(filepath.Join(absRoot, trimmed))
	if err != nil {
		return "", err
	}
	rel, err := filepath.Rel(absRoot, cleanTarget)
	if err != nil || strings.HasPrefix(rel, "..") {
		return "", fmt.Errorf("path escapes workspace root")
	}
	return cleanTarget, nil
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
