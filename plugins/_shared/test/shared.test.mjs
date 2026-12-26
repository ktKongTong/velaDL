import test from "node:test";
import assert from "node:assert/strict";
import { parseReleaseTitle } from "../release-title.ts";
import { extractAdultCode } from "../adult-code.ts";
import { parseRssDate, formatRelativeDate, formatLangLabels } from "../format.ts";
import { parseHumanSize, formatBytes } from "../size.ts";
import { extractInfoHash, buildMagnetUri } from "../magnet.ts";
import { subtitleText, buildEnqueueAction, seedersFooterItem } from "../item.ts";

test("parseReleaseTitle mirrors Kotlin fansub fixtures", () => {
  const ani = parseReleaseTitle(
    "[ANi] 葬送的芙莉莲 / Sousou no Frieren - 01 [1080P][Baha][WEB-DL][AAC AVC][CHT].mp4",
  );
  assert.equal(ani.releaseGroup, "ANi");
  assert.equal(ani.cleanTitle, "葬送的芙莉莲");
  assert.equal(ani.episode, "01");
  assert.equal(ani.resolution, "1080p");
  assert.equal(ani.codec, "AVC");
  assert.deepEqual(ani.subtitleLanguages, ["CHT"]);
  assert.equal(ani.subtitleTag, "繁");
  assert.equal(ani.isBatch, false);

  const loli = parseReleaseTitle(
    "[LoliHouse] 葬送的芙莉莲 - 01-28 [WebRip 1080p HEVC-10bit AAC][简繁内封字幕]",
  );
  assert.equal(loli.releaseGroup, "LoliHouse");
  assert.equal(loli.cleanTitle, "葬送的芙莉莲");
  assert.equal(loli.episode, "01-28");
  assert.equal(loli.isBatch, true);
  assert.equal(loli.resolution, "1080p");
  assert.equal(loli.codec, "HEVC");
  assert.deepEqual(loli.subtitleLanguages, ["CHS", "CHT"]);
  assert.equal(loli.subtitleTag, "简 繁");
  assert.equal(loli.mediaKey, ani.mediaKey);

  const nyao = parseReleaseTitle(
    "【喵萌奶茶屋】★01月新番★[葬送的芙莉莲][02][1080p][简日双语][招募翻译]",
  );
  assert.equal(nyao.releaseGroup, "喵萌奶茶屋");
  assert.equal(nyao.cleanTitle, "葬送的芙莉莲");
  assert.equal(nyao.episode, "02");
  assert.equal(nyao.resolution, "1080p");
  assert.deepEqual(nyao.subtitleLanguages, ["CHS", "JPN"]);
  assert.equal(nyao.subtitleTag, "简 日");
  assert.equal(nyao.mediaKey, ani.mediaKey);
});

test("parseReleaseTitle mirrors Kotlin English anime/movie/tv fixtures", () => {
  const nyaa = parseReleaseTitle("[SubsPlease] Frieren - 05 (1080p) [A1B2C3D4].mkv");
  assert.equal(nyaa.releaseGroup, "SubsPlease");
  assert.equal(nyaa.cleanTitle, "Frieren");
  assert.equal(nyaa.episode, "05");
  assert.equal(nyaa.resolution, "1080p");
  assert.equal(nyaa.mediaKey, "frieren");

  const movie = parseReleaseTitle(
    "Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR.H.265-FLUX.mkv",
  );
  assert.equal(movie.cleanTitle, "Dune Part Two");
  assert.equal(movie.year, 2024);
  assert.equal(movie.resolution, "2160p");
  assert.equal(movie.codec, "HEVC");
  assert.equal(movie.releaseGroup, "FLUX");
  assert.equal(movie.mediaKey, "duneparttwo");

  const tv = parseReleaseTitle("Breaking.Bad.S01E03.1080p.BluRay.x264-DEMAND");
  assert.equal(tv.cleanTitle, "Breaking Bad");
  assert.equal(tv.season, 1);
  assert.equal(tv.episode, "03");
  assert.equal(tv.episodeLabel, "S01E03");
  assert.equal(tv.resolution, "1080p");
  assert.equal(tv.codec, "AVC");
  assert.equal(tv.isBatch, false);

  const seasonPack = parseReleaseTitle("Better.Call.Saul.S06.Complete.2160p.WEB-DL.HEVC");
  assert.equal(seasonPack.cleanTitle, "Better Call Saul");
  assert.equal(seasonPack.season, 6);
  assert.equal(seasonPack.isBatch, true);
  assert.equal(seasonPack.episodeLabel, "S06 合集");

  const yts = parseReleaseTitle("Inception (2010) · 1080p · bluray");
  assert.equal(yts.cleanTitle, "Inception");
  assert.equal(yts.year, 2010);
  assert.equal(yts.resolution, "1080p");
  assert.equal(yts.mediaKey, "inception");
});

test("parseReleaseTitle rejects noise and handles edge fixtures", () => {
  for (const sample of ["", "   ", "[1080p]", "[Complete][Batch]", "1080p HEVC AAC", "12345678", "[A1B2C3D4].mkv", "OVA SP NCED", "合集 全集", "a"]) {
    const parsed = parseReleaseTitle(sample);
    assert.equal(parsed.cleanTitle, null, `expected null cleanTitle for '${sample}'`);
    assert.equal(parsed.mediaKey, null);
  }

  const spaceOdyssey = parseReleaseTitle("2001.A.Space.Odyssey.1968.2160p.UHD.BluRay.x265");
  assert.equal(spaceOdyssey.cleanTitle, "2001 A Space Odyssey");
  assert.equal(spaceOdyssey.year, 1968);
  assert.equal(spaceOdyssey.resolution, "2160p");
  assert.equal(spaceOdyssey.codec, "HEVC");

  const jpAnime = parseReleaseTitle("[VCB-Studio] 葬送のフリーレン / Sousou no Frieren 第01話 [1080p]");
  assert.equal(jpAnime.releaseGroup, "VCB-Studio");
  assert.equal(jpAnime.cleanTitle, "葬送のフリーレン");
  assert.equal(jpAnime.episode, "01");

  const uha = parseReleaseTitle(
    "【悠哈璃羽字幕社】[FX战士久留美 / FX Senshi Kurumi-chan][11][1080p HEVC][CHT_JP][繁日内嵌]",
  );
  assert.equal(uha.releaseGroup, "悠哈璃羽字幕社");
  assert.equal(uha.cleanTitle, "FX战士久留美");
  assert.equal(uha.episode, "11");
  assert.equal(uha.resolution, "1080p");
  assert.equal(uha.codec, "HEVC");
  assert.deepEqual(uha.subtitleLanguages, ["CHT", "JPN"]);
  assert.equal(uha.subtitleTag, "繁 日");

  const acg7 = parseReleaseTitle(
    "[7³ACG] 葬送的芙莉莲/Sousou no Frieren S01 | 01-28+SPx11 [简繁字幕] BDrip 1080p x265 OPUS 2.0",
  );
  assert.equal(acg7.cleanTitle, "葬送的芙莉莲");
  assert.equal(acg7.season, 1);

  const fate = parseReleaseTitle("[SubsPlease] Fate/stay night - 01 (1080p).mkv");
  assert.equal(fate.cleanTitle, "Fate/stay night");

  const zwsp = parseReleaseTitle("[7³ACG\u200B] Sousou no Frieren 葬送のフリーレン 2nd Season [BDRip 1080p x265 OPUS]");
  assert.equal(zwsp.releaseGroup, "7³ACG");
  assert.equal(zwsp.season, 2);

  const book = parseReleaseTitle("VanDine K. The Ultimate Ubuntu Handbook. A complete guide to Ubuntu Linux");
  assert.equal(book.isBatch, false);
});

test("extractAdultCode mirrors Kotlin fixtures", () => {
  assert.equal(extractAdultCode("[FHD] SSIS-001 1080p.mp4"), "SSIS-001");
  assert.equal(extractAdultCode("FC2 PPV 1234567 uncensored"), "FC2-PPV-1234567");
  assert.equal(extractAdultCode("1Pondo 010123_001 1080p"), "010123-001");
  assert.equal(extractAdultCode("IPX-416-U"), "IPX-416");
  assert.equal(extractAdultCode("hhd800.com@ABP-893_UNCENSORED_LEAKED.mp4"), "ABP-893");
  assert.equal(extractAdultCode("xxfhd.com_原版首发_SSNI-643.mp4"), "SSNI-643");
  assert.equal(extractAdultCode("SMBD-44 無碼 S Model 44"), "SMBD-44");
  assert.equal(extractAdultCode("DSVR-2028.8K"), "DSVR-2028");
  assert.equal(extractAdultCode("T28-464 Uncensored Leaked"), "T28-464");
  assert.equal(extractAdultCode("98491_3xplanet_1pondo_010123_612.mp4"), "010123-612");
  assert.equal(extractAdultCode("SMBD-44.mp4"), "SMBD-44");
  assert.equal(extractAdultCode("SMBD-44.8K.mkv"), "SMBD-44");
  assert.equal(extractAdultCode("FC2-PPV-1234567_UNCENSORED"), "FC2-PPV-1234567");
  assert.equal(extractAdultCode("hhd800.com_FC2-PPV-1234567"), "FC2-PPV-1234567");
  assert.equal(extractAdultCode("FC2-PPV-1234.mp4"), "FC2-PPV-1234");
  for (const sample of [
    "SMBD-44.1",
    "S01-001.1080p.mkv",
    "EURO-2024.1080p.HDTV.x264",
    "LIVE-2025.1080p.WEB-DL.mkv",
    "FIFA-2024.mp4",
    "NEWS-2024.1080p.HDTV.x264",
    "RFC-2616 HTTP Specification",
    "ISO-27001 Documentation",
    "Ubuntu 24.04.1 LTS Desktop amd64.iso",
    "KMS-2038 & Digital & Online Activation Suite",
    "Xbox-DEV-2026-10-Microsoft-GDKX-10.0.26100.9661",
    "Red Dead Redemption - [XBOX-360] [RF]",
    "Captain Marleau - S02E01 - HDTV-720p.mkv",
  ]) {
    assert.equal(extractAdultCode(sample), null, `expected null for '${sample}'`);
  }
});

test("date, size, format, magnet and item helpers behave as expected", () => {
  assert.equal(parseRssDate("2026-12-21T20:55:54.668"), 1797857754668);
  assert.equal(parseRssDate("2026-12-21T12:55:54.668Z"), 1797857754668);
  assert.equal(parseRssDate("Mon, 21 Dec 2026 12:55:54 GMT"), 1797857754000);
  assert.equal(parseRssDate("2026-12-21"), Date.UTC(2026, 11, 20, 16, 0, 0));
  assert.equal(parseRssDate(""), 0);

  assert.equal(parseHumanSize("1.4 GiB"), 1503238553);
  assert.equal(parseHumanSize("2.5 GiB"), 2684354560);
  assert.equal(parseHumanSize("nope"), 0);
  assert.equal(formatBytes(1503238553), "1.4 GB");
  assert.equal(formatBytes(524288000), "500 MB");
  assert.equal(formatBytes(1024), "1 KB");
  assert.equal(formatBytes(0), "");

  assert.equal(formatLangLabels("CHS,CHT,JPN,ENG,XX"), "简 繁 日 英 XX");
  assert.equal(formatRelativeDate(0), "");
  assert.equal(formatRelativeDate(Date.now()), "今天");
  assert.equal(formatRelativeDate(Date.now() - 24 * 60 * 60 * 1000), "昨天");

  assert.equal(extractInfoHash("magnet:?xt=urn:btih:short"), null);
  assert.equal(
    extractInfoHash("magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
    "0000000000000000000000000000000000000000",
  );
  assert.equal(
    extractInfoHash("magnet:?xt=urn:btih:" + "A".repeat(40)),
    "a".repeat(40),
  );
  assert.equal(
    buildMagnetUri("ABCDEF", "Frieren 01"),
    "magnet:?xt=urn:btih:abcdef&dn=Frieren+01",
  );

  assert.equal(subtitleText({ subtitleLanguages: ["CHS", "JPN"], subtitleTag: null }), "简 日");
  assert.equal(subtitleText({ subtitleLanguages: [], subtitleTag: "简" }), "简");
  assert.equal(
    buildEnqueueAction({ title: "T", magnetUri: "magnet:x", infoHash: "h", sizeBytes: 1 }).type,
    "enqueue_magnet",
  );
  assert.equal(
    buildEnqueueAction({ title: "T", torrentUrl: "https://x/t.torrent", magnetUri: "magnet:x" }).type,
    "enqueue_torrent",
  );
  assert.equal(seedersFooterItem(25).tone, "primary");
  assert.equal(seedersFooterItem(5).tone, "muted");
});
