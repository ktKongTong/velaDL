import { describe, expect, it } from "vitest";
import { parseReleaseTitle } from "../release-title.ts";
import { extractAdultCode } from "../adult-code.ts";
import { parseRssDate, formatRelativeDate, formatLangLabels } from "../format.ts";
import { parseHumanSize, formatBytes } from "../size.ts";
import { extractInfoHash, buildMagnetUri } from "../magnet.ts";
import { subtitleText, buildEnqueueAction, seedersFooterItem } from "../item.ts";

describe("@vela/plugin-shared", () => {
  it("parseReleaseTitle mirrors Kotlin fansub fixtures", () => {
    const ani = parseReleaseTitle(
      "[ANi] 葬送的芙莉莲 / Sousou no Frieren - 01 [1080P][Baha][WEB-DL][AAC AVC][CHT].mp4",
    );
    expect(ani.releaseGroup).toBe("ANi");
    expect(ani.cleanTitle).toBe("葬送的芙莉莲");
    expect(ani.episode).toBe("01");
    expect(ani.resolution).toBe("1080p");
    expect(ani.codec).toBe("AVC");
    expect(ani.subtitleLanguages).toEqual(["CHT"]);
    expect(ani.subtitleTag).toBe("繁");
    expect(ani.isBatch).toBe(false);

    const loli = parseReleaseTitle(
      "[LoliHouse] 葬送的芙莉莲 - 01-28 [WebRip 1080p HEVC-10bit AAC][简繁内封字幕]",
    );
    expect(loli.releaseGroup).toBe("LoliHouse");
    expect(loli.cleanTitle).toBe("葬送的芙莉莲");
    expect(loli.episode).toBe("01-28");
    expect(loli.isBatch).toBe(true);
    expect(loli.resolution).toBe("1080p");
    expect(loli.codec).toBe("HEVC");
    expect(loli.subtitleLanguages).toEqual(["CHS", "CHT"]);
    expect(loli.subtitleTag).toBe("简 繁");
    expect(loli.mediaKey).toBe(ani.mediaKey);

    const nyao = parseReleaseTitle(
      "【喵萌奶茶屋】★01月新番★[葬送的芙莉莲][02][1080p][简日双语][招募翻译]",
    );
    expect(nyao.releaseGroup).toBe("喵萌奶茶屋");
    expect(nyao.cleanTitle).toBe("葬送的芙莉莲");
    expect(nyao.episode).toBe("02");
    expect(nyao.resolution).toBe("1080p");
    expect(nyao.subtitleLanguages).toEqual(["CHS", "JPN"]);
    expect(nyao.subtitleTag).toBe("简 日");
    expect(nyao.mediaKey).toBe(ani.mediaKey);
  });

  it("parseReleaseTitle mirrors Kotlin English anime/movie/tv fixtures", () => {
    const nyaa = parseReleaseTitle("[SubsPlease] Frieren - 05 (1080p) [A1B2C3D4].mkv");
    expect(nyaa.releaseGroup).toBe("SubsPlease");
    expect(nyaa.cleanTitle).toBe("Frieren");
    expect(nyaa.episode).toBe("05");
    expect(nyaa.resolution).toBe("1080p");
    expect(nyaa.mediaKey).toBe("frieren");

    const movie = parseReleaseTitle(
      "Dune.Part.Two.2024.2160p.WEB-DL.DDP5.1.Atmos.DV.HDR.H.265-FLUX.mkv",
    );
    expect(movie.cleanTitle).toBe("Dune Part Two");
    expect(movie.year).toBe(2024);
    expect(movie.resolution).toBe("2160p");
    expect(movie.codec).toBe("HEVC");
    expect(movie.releaseGroup).toBe("FLUX");
    expect(movie.mediaKey).toBe("duneparttwo");

    const tv = parseReleaseTitle("Breaking.Bad.S01E03.1080p.BluRay.x264-DEMAND");
    expect(tv.cleanTitle).toBe("Breaking Bad");
    expect(tv.season).toBe(1);
    expect(tv.episode).toBe("03");
    expect(tv.episodeLabel).toBe("S01E03");
    expect(tv.resolution).toBe("1080p");
    expect(tv.codec).toBe("AVC");
    expect(tv.isBatch).toBe(false);

    const seasonPack = parseReleaseTitle("Better.Call.Saul.S06.Complete.2160p.WEB-DL.HEVC");
    expect(seasonPack.cleanTitle).toBe("Better Call Saul");
    expect(seasonPack.season).toBe(6);
    expect(seasonPack.isBatch).toBe(true);
    expect(seasonPack.episodeLabel).toBe("S06 合集");

    const yts = parseReleaseTitle("Inception (2010) · 1080p · bluray");
    expect(yts.cleanTitle).toBe("Inception");
    expect(yts.year).toBe(2010);
    expect(yts.resolution).toBe("1080p");
    expect(yts.mediaKey).toBe("inception");
  });

  it("parseReleaseTitle rejects noise and handles edge fixtures", () => {
    for (const sample of [
      "",
      "   ",
      "[1080p]",
      "[Complete][Batch]",
      "1080p HEVC AAC",
      "12345678",
      "[A1B2C3D4].mkv",
      "OVA SP NCED",
      "合集 全集",
      "a",
    ]) {
      const parsed = parseReleaseTitle(sample);
      expect(parsed.cleanTitle, `expected null cleanTitle for '${sample}'`).toBeNull();
      expect(parsed.mediaKey).toBeNull();
    }

    const spaceOdyssey = parseReleaseTitle("2001.A.Space.Odyssey.1968.2160p.UHD.BluRay.x265");
    expect(spaceOdyssey.cleanTitle).toBe("2001 A Space Odyssey");
    expect(spaceOdyssey.year).toBe(1968);
    expect(spaceOdyssey.resolution).toBe("2160p");
    expect(spaceOdyssey.codec).toBe("HEVC");

    const jpAnime = parseReleaseTitle("[VCB-Studio] 葬送のフリーレン / Sousou no Frieren 第01話 [1080p]");
    expect(jpAnime.releaseGroup).toBe("VCB-Studio");
    expect(jpAnime.cleanTitle).toBe("葬送のフリーレン");
    expect(jpAnime.episode).toBe("01");

    const uha = parseReleaseTitle(
      "【悠哈璃羽字幕社】[FX战士久留美 / FX Senshi Kurumi-chan][11][1080p HEVC][CHT_JP][繁日内嵌]",
    );
    expect(uha.releaseGroup).toBe("悠哈璃羽字幕社");
    expect(uha.cleanTitle).toBe("FX战士久留美");
    expect(uha.episode).toBe("11");
    expect(uha.resolution).toBe("1080p");
    expect(uha.codec).toBe("HEVC");
    expect(uha.subtitleLanguages).toEqual(["CHT", "JPN"]);
    expect(uha.subtitleTag).toBe("繁 日");

    const acg7 = parseReleaseTitle(
      "[7³ACG] 葬送的芙莉莲/Sousou no Frieren S01 | 01-28+SPx11 [简繁字幕] BDrip 1080p x265 OPUS 2.0",
    );
    expect(acg7.cleanTitle).toBe("葬送的芙莉莲");
    expect(acg7.season).toBe(1);

    const fate = parseReleaseTitle("[SubsPlease] Fate/stay night - 01 (1080p).mkv");
    expect(fate.cleanTitle).toBe("Fate/stay night");

    const zwsp = parseReleaseTitle("[7³ACG\u200B] Sousou no Frieren 葬送のフリーレン 2nd Season [BDRip 1080p x265 OPUS]");
    expect(zwsp.releaseGroup).toBe("7³ACG");
    expect(zwsp.season).toBe(2);

    const book = parseReleaseTitle("VanDine K. The Ultimate Ubuntu Handbook. A complete guide to Ubuntu Linux");
    expect(book.isBatch).toBe(false);
  });

  it("extractAdultCode mirrors Kotlin fixtures", () => {
    expect(extractAdultCode("[FHD] SSIS-001 1080p.mp4")).toBe("SSIS-001");
    expect(extractAdultCode("FC2 PPV 1234567 uncensored")).toBe("FC2-PPV-1234567");
    expect(extractAdultCode("1Pondo 010123_001 1080p")).toBe("010123-001");
    expect(extractAdultCode("IPX-416-U")).toBe("IPX-416");
    expect(extractAdultCode("hhd800.com@ABP-893_UNCENSORED_LEAKED.mp4")).toBe("ABP-893");
    expect(extractAdultCode("xxfhd.com_原版首发_SSNI-643.mp4")).toBe("SSNI-643");
    expect(extractAdultCode("SMBD-44 無碼 S Model 44")).toBe("SMBD-44");
    expect(extractAdultCode("DSVR-2028.8K")).toBe("DSVR-2028");
    expect(extractAdultCode("T28-464 Uncensored Leaked")).toBe("T28-464");
    expect(extractAdultCode("98491_3xplanet_1pondo_010123_612.mp4")).toBe("010123-612");
    expect(extractAdultCode("SMBD-44.mp4")).toBe("SMBD-44");
    expect(extractAdultCode("SMBD-44.8K.mkv")).toBe("SMBD-44");
    expect(extractAdultCode("FC2-PPV-1234567_UNCENSORED")).toBe("FC2-PPV-1234567");
    expect(extractAdultCode("hhd800.com_FC2-PPV-1234567")).toBe("FC2-PPV-1234567");
    expect(extractAdultCode("FC2-PPV-1234.mp4")).toBe("FC2-PPV-1234");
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
      expect(extractAdultCode(sample), `expected null for '${sample}'`).toBeNull();
    }
  });

  it("date, size, format, magnet and item helpers behave as expected", () => {
    expect(parseRssDate("2026-12-21T20:55:54.668")).toBe(1797857754668);
    expect(parseRssDate("2026-12-21T12:55:54.668Z")).toBe(1797857754668);
    expect(parseRssDate("Mon, 21 Dec 2026 12:55:54 GMT")).toBe(1797857754000);
    expect(parseRssDate("2026-12-21")).toBe(Date.UTC(2026, 11, 20, 16, 0, 0));
    expect(parseRssDate("")).toBe(0);

    expect(parseHumanSize("1.4 GiB")).toBe(1503238553);
    expect(parseHumanSize("2.5 GiB")).toBe(2684354560);
    expect(parseHumanSize("nope")).toBe(0);
    expect(formatBytes(1503238553)).toBe("1.4 GB");
    expect(formatBytes(524288000)).toBe("500 MB");
    expect(formatBytes(1024)).toBe("1 KB");
    expect(formatBytes(0)).toBe("");

    expect(formatLangLabels("CHS,CHT,JPN,ENG,XX")).toBe("简 繁 日 英 XX");
    expect(formatRelativeDate(0)).toBe("");
    expect(formatRelativeDate(Date.now())).toBe("今天");
    expect(formatRelativeDate(Date.now() - 24 * 60 * 60 * 1000)).toBe("昨天");

    expect(extractInfoHash("magnet:?xt=urn:btih:short")).toBeNull();
    expect(
      extractInfoHash("magnet:?xt=urn:btih:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"),
    ).toBe("0000000000000000000000000000000000000000");
    expect(
      extractInfoHash("magnet:?xt=urn:btih:" + "A".repeat(40)),
    ).toBe("a".repeat(40));
    expect(
      buildMagnetUri("ABCDEF", "Frieren 01"),
    ).toBe("magnet:?xt=urn:btih:abcdef&dn=Frieren+01");

    expect(subtitleText({ subtitleLanguages: ["CHS", "JPN"], subtitleTag: null })).toBe("简 日");
    expect(subtitleText({ subtitleLanguages: [], subtitleTag: "简" })).toBe("简");
    expect(
      buildEnqueueAction({ title: "T", magnetUri: "magnet:x", infoHash: "h", sizeBytes: 1 }).type,
    ).toBe("enqueue_magnet");
    expect(
      buildEnqueueAction({ title: "T", torrentUrl: "https://x/t.torrent", magnetUri: "magnet:x" }).type,
    ).toBe("enqueue_torrent");
    expect(seedersFooterItem(25).tone).toBe("primary");
    expect(seedersFooterItem(5).tone).toBe("muted");
  });
});
