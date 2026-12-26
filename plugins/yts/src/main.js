import { fetchText, resolveEndpointUrl } from "../../_shared/http.js";
import { PAGE_SIZE, buildYtsTorrents, buildYtsSearchItem, buildYtsDetail } from "./item.js";

export async function search(req) {
  const base = resolveEndpointUrl(req.source.baseUrl, "https://yts.pw", "/api/v2");
  const page = Math.max(1, parseInt(req.cursor || "1", 10) || 1);
  const encoded = encodeURIComponent((req.query || "").trim());
  const url = base + "/list_movies.json?query_term=" + encoded + "&limit=" + PAGE_SIZE + "&page=" + page + "&sort_by=seeds";
  const root = JSON.parse(await fetchText(url));
  if (String(root.status || "").toLowerCase() === "error") {
    throw new Error(root.status_message || "YTS 查询错误");
  }

  const data = root.data || {};
  const movies = Array.isArray(data.movies) ? data.movies : [];
  const movieCount = typeof data.movie_count === "number" ? data.movie_count : null;
  const limit = parseInt(data.limit, 10) || PAGE_SIZE;
  const pageNumber = parseInt(data.page_number, 10) || page;

  const items = [];
  for (let i = 0; i < movies.length; i++) {
    const movie = movies[i];
    if (!movie) continue;
    const movieTitle = String(movie.title || movie.title_english || movie.title_long || "").trim();
    if (!movieTitle) continue;
    const validTorrents = buildYtsTorrents(movie.torrents);
    if (validTorrents.length === 0) continue;
    items.push(buildYtsSearchItem(req, movie, validTorrents, i));
  }

  let nextCursor = null;
  if (movies.length > 0) {
    if (movieCount !== null && pageNumber * limit < movieCount) {
      nextCursor = String(pageNumber + 1);
    } else if (movieCount === null && movies.length >= limit) {
      nextCursor = String(pageNumber + 1);
    }
  }
  return { items: items, nextCursor: nextCursor };
}

export async function loadDetail(req) {
  return buildYtsDetail(req);
}
