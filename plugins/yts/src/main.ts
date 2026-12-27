import { fetchText, resolveEndpointUrl } from "@vela/plugin-shared/http";
import type {
  PluginDetailModel,
  PluginDetailRequest,
  PluginSearchItem,
  PluginSearchPage,
  PluginSearchRequest,
} from "@vela/plugin-shared/types";
import {
  PAGE_SIZE,
  buildYtsTorrents,
  buildYtsSearchItem,
  buildYtsDetail,
  type YtsMovieRaw,
  type YtsPayload,
} from "./item.ts";

interface YtsListResponse {
  status?: string;
  status_message?: string;
  data?: {
    movies?: YtsMovieRaw[];
    movie_count?: number;
    limit?: number | string;
    page_number?: number | string;
  };
}

export async function search(req: PluginSearchRequest): Promise<PluginSearchPage<YtsPayload>> {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://yts.pw", "/api/v2");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = encodeURIComponent((req.query || "").trim());
  const url = base + "/list_movies.json?query_term=" + encoded + "&limit=" + PAGE_SIZE + "&page=" + page + "&sort_by=seeds";
  const root = JSON.parse(await fetchText(url)) as YtsListResponse;
  if (String(root.status || "").toLowerCase() === "error") {
    throw new Error(root.status_message || "YTS 查询错误");
  }

  const data = root.data || {};
  const movies = Array.isArray(data.movies) ? data.movies : [];
  const movieCount = typeof data.movie_count === "number" ? data.movie_count : null;
  const limit = parseInt(String(data.limit ?? ""), 10) || PAGE_SIZE;
  const pageNumber = parseInt(String(data.page_number ?? ""), 10) || page;

  const items: PluginSearchItem<YtsPayload>[] = [];
  for (let i = 0; i < movies.length; i++) {
    const movie = movies[i];
    if (!movie) continue;
    const movieTitle = String(movie.title || movie.title_english || movie.title_long || "").trim();
    if (!movieTitle) continue;
    const validTorrents = buildYtsTorrents(movie.torrents);
    if (validTorrents.length === 0) continue;
    items.push(buildYtsSearchItem(req, movie, validTorrents, i));
  }

  let nextCursor: string | null = null;
  if (movies.length > 0) {
    if (movieCount !== null && pageNumber * limit < movieCount) {
      nextCursor = String(pageNumber + 1);
    } else if (movieCount === null && movies.length >= limit) {
      nextCursor = String(pageNumber + 1);
    }
  }
  return { items: items, nextCursor: nextCursor };
}

export async function loadDetail(req: PluginDetailRequest<YtsPayload>): Promise<PluginDetailModel> {
  return buildYtsDetail(req);
}
