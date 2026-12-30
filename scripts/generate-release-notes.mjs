#!/usr/bin/env node
import { execFileSync } from "node:child_process";
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname } from "node:path";
import { pathToFileURL } from "node:url";

const RECORD_START = "\x1eCOMMIT\x1f";
const FIELDS_END = "\x1d";
const FIELD_SEP = "\x1f";

const IGNORED_TYPES = new Set([
  "docs",
  "chore",
  "ci",
  "test",
  "style",
  "build",
  "wip",
  "fixup",
]);

const INTERNAL_PATH_PREFIXES = [
  "docs/",
  ".github/",
  ".agents/",
  "assets/",
  "scripts/",
];

const INTERNAL_EXACT_PATHS = new Set([
  "README.md",
  "AGENTS.md",
  "LICENSE",
  ".gitignore",
]);

const DEFAULT_LLM_BASE_URL = "https://api.openai.com/v1";
const LLM_TIMEOUT_MS = 30_000;
const LLM_MAX_ATTEMPTS = 2;
const MAX_BODY_CHARS = 300;
const MAX_COMMITS_FOR_LLM = 120;

export function parseArgs(argv) {
  const args = {
    tag: "",
    from: "",
    to: "HEAD",
    repo: "",
    out: "",
    dryRun: false,
    noLlm: false,
  };

  for (let i = 0; i < argv.length; i += 1) {
    const token = argv[i];
    switch (token) {
      case "--tag":
        args.tag = argv[++i] ?? "";
        break;
      case "--from":
        args.from = argv[++i] ?? "";
        break;
      case "--to":
        args.to = argv[++i] ?? "HEAD";
        break;
      case "--repo":
        args.repo = argv[++i] ?? "";
        break;
      case "--out":
        args.out = argv[++i] ?? "";
        break;
      case "--dry-run":
        args.dryRun = true;
        break;
      case "--no-llm":
        args.noLlm = true;
        break;
      case "-h":
      case "--help":
        args.help = true;
        break;
      default:
        throw new Error(`Unknown argument: ${token}`);
    }
  }

  return args;
}

export function parseConventionalSubject(subject) {
  const trimmed = (subject ?? "").trim();
  const match = trimmed.match(/^([a-zA-Z]+)(?:\(([^)]+)\))?(!)?:\s*(.+)$/);
  if (!match) {
    return {
      type: "other",
      scope: "",
      breaking: false,
      description: trimmed,
      raw: trimmed,
    };
  }
  return {
    type: match[1].toLowerCase(),
    scope: (match[2] ?? "").trim(),
    breaking: Boolean(match[3]),
    description: match[4].trim(),
    raw: trimmed,
  };
}

export function parseGitLog(rawOutput) {
  if (!rawOutput || !rawOutput.trim()) {
    return [];
  }

  const commits = [];
  const chunks = rawOutput.split(RECORD_START);

  for (const chunk of chunks) {
    if (!chunk.trim()) continue;
    const endIdx = chunk.indexOf(FIELDS_END);
    if (endIdx === -1) continue;

    const header = chunk.slice(0, endIdx);
    const filesPart = chunk.slice(endIdx + FIELDS_END.length);
    const [hash = "", shortHash = "", subject = "", body = ""] = header.split(FIELD_SEP);
    const files = filesPart
      .split(/\r?\n/)
      .map((line) => line.trim())
      .filter(Boolean);

    const parsed = parseConventionalSubject(subject);
    commits.push({
      hash: hash.trim(),
      shortHash: shortHash.trim(),
      subject: subject.trim(),
      body: body.trim().slice(0, MAX_BODY_CHARS),
      files,
      ...parsed,
    });
  }

  return commits;
}

export function isInternalOnlyPath(filePath) {
  const normalized = filePath.trim().replace(/^\.\//, "");
  if (!normalized) return true;
  if (INTERNAL_EXACT_PATHS.has(normalized)) return true;
  if (INTERNAL_PATH_PREFIXES.some((prefix) => normalized.startsWith(prefix))) return true;
  return normalized.endsWith(".md") && !normalized.startsWith("plugins/");
}

export function filterCommits(commits) {
  const cancelledIndices = new Set();
  const activeBySubject = new Map();

  for (let i = 0; i < commits.length; i += 1) {
    const commit = commits[i];
    const revertMatch = commit.subject.match(/^Revert\s+"(.+)"$/);
    if (revertMatch) {
      const targetSubject = revertMatch[1].trim();
      const targetQueue = activeBySubject.get(targetSubject);
      if (targetQueue && targetQueue.length > 0) {
        const revertedIdx = targetQueue.pop();
        cancelledIndices.add(revertedIdx);
        cancelledIndices.add(i);
        continue;
      }
      // Unmatched revert stays visible for transparency.
    } else {
      const queue = activeBySubject.get(commit.subject) ?? [];
      queue.push(i);
      activeBySubject.set(commit.subject, queue);
    }
  }

  return commits.filter((commit, idx) => {
    if (cancelledIndices.has(idx)) return false;
    if (IGNORED_TYPES.has(commit.type) && !commit.breaking) return false;
    if (commit.files.length > 0 && commit.files.every(isInternalOnlyPath)) return false;
    return true;
  });
}

export function parseGitHubRepo(remoteUrl) {
  if (!remoteUrl) return "";
  const trimmed = remoteUrl.trim();
  const sshMatch = trimmed.match(/github\.com[:/]([^/\s]+\/[^/\s]+?)(?:\.git)?$/i);
  return sshMatch ? sshMatch[1] : "";
}

export function buildCompareFooter(repo, from, tag) {
  if (!repo || !from || !tag) return "";
  return `**完整变更**: https://github.com/${repo}/compare/${from}...${tag}`;
}

export function normalizeMarkdown(rawText) {
  if (!rawText) return "";
  let text = rawText.trim();
  // Strip outer markdown code fence if the model wrapped the entire response.
  const fenceMatch = text.match(/^```(?:markdown|md)?\s*\n([\s\S]*?)\n```$/i);
  if (fenceMatch) {
    text = fenceMatch[1].trim();
  }
  // Remove trailing compare lines generated by the model to avoid duplication.
  const lines = text
    .split(/\r?\n/)
    .filter((line) => !/^\*{0,2}(?:full changelog|完整变更)\*{0,2}\s*[:：]/i.test(line.trim()));

  return lines
    .join("\n")
    .replace(/\n{3,}/g, "\n\n")
    .trim();
}

export function appendFooter(body, footer) {
  const cleanBody = body.trim();
  if (!footer) return cleanBody;
  if (!cleanBody) return footer;
  return `${cleanBody}\n\n${footer}`;
}

function formatFallbackBullet(commit) {
  const prefix = commit.scope ? `**${commit.scope}**: ` : "";
  const breaking = commit.breaking ? "[破坏性变更] " : "";
  return `- ${breaking}${prefix}${commit.description}`;
}

export function buildFallbackNotes(commits, { repo = "", from = "", tag = "" } = {}) {
  const groups = {
    breaking: [],
    feat: [],
    fix: [],
    perf: [],
    other: [],
  };

  for (const commit of commits) {
    if (commit.breaking) {
      groups.breaking.push(commit);
    } else if (commit.type === "feat") {
      groups.feat.push(commit);
    } else if (commit.type === "fix") {
      groups.fix.push(commit);
    } else if (commit.type === "perf" || commit.type === "refactor") {
      groups.perf.push(commit);
    } else {
      groups.other.push(commit);
    }
  }

  const sections = [];
  const pushSection = (title, items) => {
    if (items.length === 0) return;
    sections.push(`## ${title}\n\n${items.map(formatFallbackBullet).join("\n")}`);
  };

  pushSection("破坏性变更", groups.breaking);
  pushSection("新增功能", groups.feat);
  pushSection("问题修复", groups.fix);
  pushSection("性能与优化", groups.perf);
  pushSection("其他调整", groups.other);

  const body = sections.length > 0 ? sections.join("\n\n") : "常规维护与内部优化。";
  return appendFooter(body, buildCompareFooter(repo, from, tag));
}

export function buildPromptMessages(commits, { tag, from }) {
  const sliced = commits.slice(-MAX_COMMITS_FOR_LLM);
  const formattedCommits = sliced.map((commit, idx) => {
    const scopePart = commit.scope ? `(${commit.scope})` : "";
    const topDirs = Array.from(
      new Set(
        commit.files.map((file) => {
          const parts = file.split("/");
          return parts.length > 1 ? `${parts[0]}/${parts[1] ?? ""}`.replace(/\/$/, "") : file;
        }),
      ),
    ).slice(0, 6);
    const bodyLine = commit.body ? `\n   body: ${commit.body.replace(/\s+/g, " ")}` : "";
    const filesLine = topDirs.length > 0 ? `\n   paths: ${topDirs.join(", ")}` : "";
    return `${idx + 1}. [${commit.shortHash}] ${commit.type}${scopePart}${commit.breaking ? "!" : ""}: ${commit.description}${bodyLine}${filesLine}`;
  });

  const baselineLabel = from ? `上一已发布版本 ${from}` : "首个版本";
  const systemPrompt = [
    "你是 Android 应用 velaDL 的发版说明编辑，负责根据按时间正序排列的 Git 提交生成简洁、准确、面向最终用户的简体中文 Release Notes（Markdown 格式）。",
    "",
    "核心归并规则（非常重要）：",
    `1. 站在 ${baselineLabel} 用户的视角写 ${tag} 的变化。`,
    "2. 如果同一批提交中，先由 feat 引入某个新功能，紧接着的 fix / refactor / perf 是在修这个新功能自身引入的 bug、review 意见、UI/样式微调或边界问题，必须把它们合并进该新功能的一条描述里，不要把这些中间 fix 单独列进「问题修复」。",
    `3. 只有修复 ${baselineLabel} 中已存在问题的 fix，才放进「## 问题修复」。`,
    "4. 忽略纯内部重构、测试、构建、文档、CI 和无用户感知的改动。",
    "5. 不要臆造提交中未提及的功能或数字。",
    "",
    "输出格式要求：",
    "- 仅使用以下按需出现的二级标题：`## 新增功能`、`## 问题修复`、`## 性能与优化`、`## 其他调整`（无内容则省略该分组）。",
    "- 每条使用 `- ` 单行中文要点，简洁易读（建议每条不超过 35 字），可适度使用 `**粗体**` 或 `` `行内代码` ``。",
    "- 禁止使用 HTML、表格、commit SHA、代码块，也不要在末尾自行输出 Full Changelog / 完整变更链接。",
    "- 如果确实没有面向用户的变化，仅输出：`常规维护与内部优化。`",
  ].join("\n");

  const userPrompt = [
    `目标版本：${tag}`,
    `对比基线：${from || "无（首次发版）"}`,
    `提交列表（共 ${sliced.length} 条，按时间从旧到新）：`,
    "",
    formattedCommits.join("\n"),
  ].join("\n");

  return [
    { role: "system", content: systemPrompt },
    { role: "user", content: userPrompt },
  ];
}

export function resolveLlmConfig(env = process.env, { noLlm = false } = {}) {
  if (noLlm) {
    return { enabled: false, reason: "LLM disabled by --no-llm" };
  }
  const apiKey = (env.CHANGELOG_LLM_API_KEY ?? "").trim();
  const model = (env.CHANGELOG_LLM_MODEL ?? "").trim();
  const baseUrl = (env.CHANGELOG_LLM_BASE_URL ?? "").trim() || DEFAULT_LLM_BASE_URL;

  if (!apiKey || !model) {
    const missing = [];
    if (!apiKey) missing.push("CHANGELOG_LLM_API_KEY");
    if (!model) missing.push("CHANGELOG_LLM_MODEL");
    return {
      enabled: false,
      reason: `LLM skipped (${missing.join(", ")} not configured)`,
    };
  }

  return {
    enabled: true,
    apiKey,
    model,
    baseUrl: baseUrl.replace(/\/+$/, ""),
  };
}

export async function requestLlmSummary(messages, config, fetchImpl = fetch) {
  const endpoint = `${config.baseUrl}/chat/completions`;
  let lastError = null;

  for (let attempt = 1; attempt <= LLM_MAX_ATTEMPTS; attempt += 1) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), LLM_TIMEOUT_MS);
    try {
      const response = await fetchImpl(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Authorization: `Bearer ${config.apiKey}`,
        },
        body: JSON.stringify({
          model: config.model,
          temperature: 0.2,
          messages,
        }),
        signal: controller.signal,
      });

      if (!response.ok) {
        const errText = await response.text().catch(() => "");
        const error = new Error(`LLM API returned HTTP ${response.status}: ${errText.slice(0, 200)}`);
        if (response.status >= 500 || response.status === 429) {
          lastError = error;
          continue;
        }
        throw error;
      }

      const data = await response.json();
      const content = data?.choices?.[0]?.message?.content;
      if (typeof content !== "string") {
        throw new Error("LLM API response missing choices[0].message.content");
      }

      const normalized = normalizeMarkdown(content);
      if (!normalized) {
        throw new Error("LLM API returned empty release notes");
      }
      return normalized;
    } catch (error) {
      lastError = error;
      const retryable = error?.name === "AbortError" || /HTTP (?:5\d\d|429)|fetch failed|ECONNRESET|ETIMEDOUT/i.test(String(error?.message ?? ""));
      if (!retryable || attempt === LLM_MAX_ATTEMPTS) {
        throw error;
      }
    } finally {
      clearTimeout(timer);
    }
  }

  throw lastError ?? new Error("LLM request failed");
}

export async function generateReleaseNotes({
  commits,
  tag,
  from = "",
  repo = "",
  env = process.env,
  noLlm = false,
  fetchImpl = fetch,
  log = () => {},
  warn = () => {},
}) {
  const filtered = filterCommits(commits);
  const footer = buildCompareFooter(repo, from, tag);

  if (filtered.length === 0) {
    log("No user-facing commits found after filtering; using maintenance summary.");
    return appendFooter("常规维护与内部优化。", footer);
  }

  const llmConfig = resolveLlmConfig(env, { noLlm });
  if (!llmConfig.enabled) {
    log(`${llmConfig.reason}; using rule-based changelog.`);
    return buildFallbackNotes(filtered, { repo, from, tag });
  }

  try {
    const messages = buildPromptMessages(filtered, { tag, from });
    const summary = await requestLlmSummary(messages, llmConfig, fetchImpl);
    log(`Generated release notes via LLM (${llmConfig.model}).`);
    return appendFooter(summary, footer);
  } catch (error) {
    warn(`LLM changelog generation failed (${error?.message ?? error}); falling back to rule-based notes.`);
    return buildFallbackNotes(filtered, { repo, from, tag });
  }
}

function runGit(args) {
  return execFileSync("git", args, { encoding: "utf8", maxBuffer: 20 * 1024 * 1024 });
}

const STABLE_TAG_RE = /^v\d+\.\d+\.\d+$/;
const NIGHTLY_TAG_RE = /^v\d+\.\d+\.\d+-nightly\.\d+(?:\.\d+)?$/;

export function isNightlyTag(tag) {
  return NIGHTLY_TAG_RE.test((tag ?? "").trim());
}

export function selectPreviousTag(currentTag, candidates, distanceFn) {
  const isNightly = isNightlyTag(currentTag);
  const eligible = candidates
    .map((line) => line.trim())
    .filter((tag) => tag && tag !== currentTag)
    .filter((tag) => (isNightly ? STABLE_TAG_RE.test(tag) || NIGHTLY_TAG_RE.test(tag) : STABLE_TAG_RE.test(tag)));

  if (eligible.length === 0) return "";
  if (!isNightly) return eligible[0];

  let bestTag = "";
  let bestDistance = Number.POSITIVE_INFINITY;
  for (const tag of eligible) {
    const distance = distanceFn(tag);
    if (distance < bestDistance) {
      bestDistance = distance;
      bestTag = tag;
    } else if (distance === bestDistance && NIGHTLY_TAG_RE.test(tag) && !NIGHTLY_TAG_RE.test(bestTag)) {
      bestTag = tag;
    }
  }
  return bestTag;
}

export function resolvePreviousTag(currentTag, toRef = "HEAD") {
  const output = runGit(["tag", "--list", "v*", "--sort=-v:refname", "--merged", toRef]);
  const tags = output.split(/\r?\n/);
  return selectPreviousTag(currentTag, tags, (tag) => {
    const count = runGit(["rev-list", "--count", `${tag}..${toRef}`]).trim();
    const parsed = Number.parseInt(count, 10);
    return Number.isNaN(parsed) ? Number.POSITIVE_INFINITY : parsed;
  });
}

function resolveRepo(explicitRepo) {
  if (explicitRepo) return explicitRepo;
  if (process.env.GITHUB_REPOSITORY) return process.env.GITHUB_REPOSITORY;
  try {
    return parseGitHubRepo(runGit(["remote", "get-url", "origin"]));
  } catch {
    return "";
  }
}

function logNotice(msg) {
  if (process.env.GITHUB_ACTIONS === "true") {
    console.error(`::notice::${msg}`);
  } else {
    console.error(`[info] ${msg}`);
  }
}

function logWarning(msg) {
  if (process.env.GITHUB_ACTIONS === "true") {
    console.error(`::warning::${msg}`);
  } else {
    console.error(`[warn] ${msg}`);
  }
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  if (args.help) {
    console.log("Usage: generate-release-notes.mjs --tag <tag> [--from <prevTag>] [--to <ref>] [--repo <owner/repo>] [--out <path>] [--no-llm] [--dry-run]");
    return;
  }
  if (!args.tag) {
    throw new Error("--tag is required");
  }

  const from = args.from || resolvePreviousTag(args.tag, args.to);
  const repo = resolveRepo(args.repo);
  const range = from ? `${from}..${args.to}` : args.to;

  const rawLog = runGit([
    "log",
    "--reverse",
    "--no-merges",
    "--name-only",
    `--format=${RECORD_START}%H${FIELD_SEP}%h${FIELD_SEP}%s${FIELD_SEP}%b${FIELDS_END}`,
    range,
  ]);
  const commits = parseGitLog(rawLog);

  const notes = await generateReleaseNotes({
    commits,
    tag: args.tag,
    from,
    repo,
    env: process.env,
    noLlm: args.noLlm,
    log: logNotice,
    warn: logWarning,
  });

  if (args.out && !args.dryRun) {
    mkdirSync(dirname(args.out), { recursive: true });
    writeFileSync(args.out, `${notes}\n`, "utf8");
    logNotice(`Wrote release notes to ${args.out} (range: ${range}, commits: ${commits.length}).`);
  } else {
    process.stdout.write(`${notes}\n`);
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error) => {
    console.error(`[error] ${error?.message ?? error}`);
    process.exit(1);
  });
}
