# Taseo Control

Taseo Control is a stateless Paseo plugin for managing local coding agents, standard LLM API environment variables, and PRoot runtime storage on Android mobile devices.

## How it works

The plugin stores no long-term state of its own. Provider installation status, available models, and diagnostics are read dynamically from the Paseo SDK (`providers.snapshot`, `providers.listModels`, `providers.diagnostic`). Standard API keys (`DEEPSEEK_API_KEY`, `OPENAI_API_KEY`, `OPENROUTER_API_KEY`, `OPENCODE_API_KEY`) are read and written directly under Paseo's own `config.json` (`agents.providers.<id>.env`) and hot-reloaded via Paseo.

## Setup

Install and run inside a Taseo Debian arm64 runtime with Paseo 0.22.0 or later.

## Capabilities and limits

- Supports standard upstream installation and removal of Pi, Codex, OpenCode, and Oh My Pi with live progress steps and streaming logs, while keeping Paseo's native Update workflow intact.
- Dynamically displays any additional providers installed manually or by an AI agent inside the environment.
- Displays PRoot Linux storage footprint, free device space, sanitized daemon logs, cache cleanup, and engine restart.
- Requires network access for upstream package downloads and optional `/models` endpoint checks.
