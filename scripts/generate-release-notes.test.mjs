import assert from "node:assert/strict";
import test from "node:test";
import {
  buildFallbackNotes,
  buildPromptMessages,
  filterCommits,
  generateReleaseNotes,
  normalizeMarkdown,
  parseGitHubRepo,
  parseGitLog,
  resolveLlmConfig,
  selectPreviousTag,
} from "./generate-release-notes.mjs";

const SAMPLE_RAW_LOG = [
  `\x1eCOMMIT\x1f1111111\x1f111\x1ffeat(player): add built-in Media3 player\x1fIncludes PiP and subtitles\x1d`,
  `app/src/main/kotlin/Player.kt`,
  `\x1eCOMMIT\x1f2222222\x1f222\x1ffix(player): fix PiP subtitle scaling\x1f\x1d`,
  `app/src/main/kotlin/Player.kt`,
  `\x1eCOMMIT\x1f3333333\x1f333\x1fdocs: add QQ group link\x1f\x1d`,
  `docs/index.md`,
  `\x1eCOMMIT\x1f4444444\x1f444\x1ffeat(docs): temporary banner\x1f\x1d`,
  `docs/banner.md`,
  `\x1eCOMMIT\x1f5555555\x1f555\x1fRevert "feat(docs): temporary banner"\x1f\x1d`,
  `docs/banner.md`,
  `\x1eCOMMIT\x1f6666666\x1f666\x1ffeat(search): persist source order\x1f\x1d`,
  `app/src/main/kotlin/Search.kt`,
  `\x1eCOMMIT\x1f7777777\x1f777\x1fci(plugins): tweak workflow\x1f\x1d`,
  `.github/workflows/plugins.yml`,
  `\x1eCOMMIT\x1f8888888\x1f888\x1ffix: update plugin parser\x1f\x1d`,
  `plugins/example/index.ts`,
].join("\n");

test("parseGitLog extracts hash, subject, body, and changed files", () => {
  const commits = parseGitLog(SAMPLE_RAW_LOG);
  assert.equal(commits.length, 8);
  assert.equal(commits[0].type, "feat");
  assert.equal(commits[0].scope, "player");
  assert.equal(commits[0].description, "add built-in Media3 player");
  assert.equal(commits[0].body, "Includes PiP and subtitles");
  assert.deepEqual(commits[0].files, ["app/src/main/kotlin/Player.kt"]);
});

test("filterCommits drops noise types, internal-only files, and cancelled revert pairs", () => {
  const commits = parseGitLog(SAMPLE_RAW_LOG);
  const filtered = filterCommits(commits);
  assert.deepEqual(
    filtered.map((c) => c.shortHash),
    ["111", "222", "666", "888"],
  );
});

test("filterCommits cancels revert pair even when files are app files", () => {
  const raw = [
    `\x1eCOMMIT\x1fa\x1fa\x1ffeat(ui): add experiment\x1f\x1d`,
    `app/src/Foo.kt`,
    `\x1eCOMMIT\x1fb\x1fb\x1fRevert "feat(ui): add experiment"\x1f\x1d`,
    `app/src/Foo.kt`,
    `\x1eCOMMIT\x1fc\x1fc\x1ffix(ui): keep real fix\x1f\x1d`,
    `app/src/Bar.kt`,
  ].join("\n");
  const filtered = filterCommits(parseGitLog(raw));
  assert.deepEqual(
    filtered.map((c) => c.shortHash),
    ["c"],
  );
});

test("resolveLlmConfig skips LLM when required env vars are missing", () => {
  assert.equal(resolveLlmConfig({}).enabled, false);
  assert.equal(resolveLlmConfig({ CHANGELOG_LLM_API_KEY: "sk-test" }).enabled, false);
  assert.equal(resolveLlmConfig({ CHANGELOG_LLM_MODEL: "gpt-4.1-mini" }).enabled, false);
  assert.equal(
    resolveLlmConfig({ CHANGELOG_LLM_API_KEY: "sk-test", CHANGELOG_LLM_MODEL: "gpt-4.1-mini" }, { noLlm: true }).enabled,
    false,
  );
  const configured = resolveLlmConfig({
    CHANGELOG_LLM_API_KEY: "sk-test",
    CHANGELOG_LLM_MODEL: "gpt-4.1-mini",
    CHANGELOG_LLM_BASE_URL: "https://example.com/v1/",
  });
  assert.equal(configured.enabled, true);
  assert.equal(configured.baseUrl, "https://example.com/v1");
});

test("generateReleaseNotes skips network call when LLM env vars are absent", async () => {
  let called = false;
  const notes = await generateReleaseNotes({
    commits: parseGitLog(SAMPLE_RAW_LOG),
    tag: "v0.1.9",
    from: "v0.1.8",
    repo: "ktKongTong/velaDL",
    env: {},
    fetchImpl: async () => {
      called = true;
      throw new Error("should not be called");
    },
  });
  assert.equal(called, false);
  assert.match(notes, /## 新增功能/);
  assert.match(notes, /## 问题修复/);
  assert.match(notes, /\*\*完整变更\*\*: https:\/\/github\.com\/ktKongTong\/velaDL\/compare\/v0\.1\.8\.\.\.v0\.1\.9/);
});

test("generateReleaseNotes uses LLM response and appends compare footer", async () => {
  const notes = await generateReleaseNotes({
    commits: parseGitLog(SAMPLE_RAW_LOG),
    tag: "v0.1.9",
    from: "v0.1.8",
    repo: "ktKongTong/velaDL",
    env: {
      CHANGELOG_LLM_API_KEY: "sk-test",
      CHANGELOG_LLM_MODEL: "test-model",
      CHANGELOG_LLM_BASE_URL: "https://llm.example/v1",
    },
    fetchImpl: async (url, init) => {
      assert.equal(url, "https://llm.example/v1/chat/completions");
      const body = JSON.parse(init.body);
      assert.equal(body.model, "test-model");
      assert.equal(body.messages.length, 2);
      return new Response(
        JSON.stringify({
          choices: [
            {
              message: {
                content: "```markdown\n## 新增功能\n\n- 新增内置播放器，支持画中画与字幕\n- 支持搜索源排序持久化\n\n**Full Changelog**: https://ignore-me\n```",
              },
            },
          ],
        }),
        { status: 200, headers: { "Content-Type": "application/json" } },
      );
    },
  });
  assert.equal(
    notes,
    "## 新增功能\n\n- 新增内置播放器，支持画中画与字幕\n- 支持搜索源排序持久化\n\n**完整变更**: https://github.com/ktKongTong/velaDL/compare/v0.1.8...v0.1.9",
  );
});

test("generateReleaseNotes falls back to rule-based notes on LLM failure", async () => {
  const warnings = [];
  const notes = await generateReleaseNotes({
    commits: parseGitLog(SAMPLE_RAW_LOG),
    tag: "v0.1.9",
    from: "v0.1.8",
    repo: "ktKongTong/velaDL",
    env: {
      CHANGELOG_LLM_API_KEY: "sk-test",
      CHANGELOG_LLM_MODEL: "test-model",
    },
    fetchImpl: async () => new Response("internal error", { status: 500 }),
    warn: (msg) => warnings.push(msg),
  });
  assert.equal(warnings.length, 1);
  assert.match(notes, /## 新增功能/);
  assert.match(notes, /add built-in Media3 player/);
});

test("normalizeMarkdown strips outer fence and duplicate changelog lines", () => {
  const cleaned = normalizeMarkdown("```md\n## 新增功能\n\n- 支持 A\n\n**完整变更**: foo\n```");
  assert.equal(cleaned, "## 新增功能\n\n- 支持 A");
});

test("buildPromptMessages keeps commits in order and includes deduplication guidance", () => {
  const commits = filterCommits(parseGitLog(SAMPLE_RAW_LOG));
  const [system, user] = buildPromptMessages(commits, { tag: "v0.1.9", from: "v0.1.8" });
  assert.match(system.content, /合并进该新功能/);
  assert.ok(user.content.indexOf("111") < user.content.indexOf("222"));
});

test("buildFallbackNotes handles empty commit list and parseGitHubRepo handles ssh/https", () => {
  const notes = buildFallbackNotes([], { repo: "ktKongTong/velaDL", from: "v0.1.8", tag: "v0.1.9" });
  assert.equal(
    notes,
    "常规维护与内部优化。\n\n**完整变更**: https://github.com/ktKongTong/velaDL/compare/v0.1.8...v0.1.9",
  );
  assert.equal(parseGitHubRepo("git@github.com:ktKongTong/velaDL.git"), "ktKongTong/velaDL");
  assert.equal(parseGitHubRepo("https://github.com/ktKongTong/velaDL.git"), "ktKongTong/velaDL");
});

test("selectPreviousTag compares stable to previous stable and nightly to nearest tag", () => {
  const tags = [
    "v0.1.10-nightly.20261230.7",
    "v0.1.10-nightly.20261230.6",
    "v0.1.9",
    "v0.1.9-nightly.20261229",
    "v0.1.8",
  ];
  const distances = {
    "v0.1.10-nightly.20261230.6": 2,
    "v0.1.9": 8,
    "v0.1.9-nightly.20261229": 20,
    "v0.1.8": 30,
  };

  assert.equal(
    selectPreviousTag("v0.1.10", tags, (t) => distances[t] ?? 999),
    "v0.1.9",
  );
  assert.equal(
    selectPreviousTag("v0.1.10-nightly.20261230.7", tags, (t) => distances[t] ?? 999),
    "v0.1.10-nightly.20261230.6",
  );
  assert.equal(
    selectPreviousTag(
      "v0.1.10-nightly.20261230.6",
      ["v0.1.10-nightly.20261230.6", "v0.1.9", "v0.1.9-nightly.20261229"],
      (t) => ({ "v0.1.9": 5, "v0.1.9-nightly.20261229": 12 })[t] ?? 999,
    ),
    "v0.1.9",
  );
  assert.equal(
    selectPreviousTag(
      "v0.1.10-nightly.20261230.7",
      ["v0.1.10-nightly.20261230.7", "v0.1.10-nightly.20261230.6", "v0.1.9"],
      (t) => ({ "v0.1.10-nightly.20261230.6": 4, "v0.1.9": 4 })[t] ?? 999,
    ),
    "v0.1.10-nightly.20261230.6",
  );
});
