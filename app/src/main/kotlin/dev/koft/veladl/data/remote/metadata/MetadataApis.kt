package dev.koft.veladl.data.remote.metadata

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Url

interface MikanApi {
    @GET
    suspend fun fetchPage(@Url url: String): String
}

interface BangumiApi {
    @Headers("Accept: application/json")
    @GET
    suspend fun fetchSubjectFrom(@Url url: String, @Header("Authorization") authorization: String?): String

    @Headers("Accept: application/json")
    @GET
    suspend fun searchLegacyFrom(@Url url: String, @Header("Authorization") authorization: String?): String

    @Headers("Accept: application/json", "Content-Type: application/json; charset=utf-8")
    @POST
    suspend fun searchSubjectsFrom(@Url url: String, @Header("Authorization") authorization: String?, @Body payload: String): String

    @Headers("Accept: application/json")
    @GET
    suspend fun fetchMeFrom(@Url url: String, @Header("Authorization") authorization: String?): String

    @Headers("Accept: application/json")
    @GET("v0/subjects/{id}")
    suspend fun fetchSubject(@Path("id") subjectId: Long): String

    @Headers("Accept: application/json")
    @GET("search/subject/{query}?type=2&responseGroup=medium&max_results=5")
    suspend fun searchLegacy(@Path(value = "query", encoded = true) encodedQuery: String): String

    @Headers("Accept: application/json", "Content-Type: application/json; charset=utf-8")
    @POST("v0/search/subjects")
    suspend fun searchSubjects(@Query("limit") limit: Int, @Body payload: String): String
}

interface ImdbSuggestionApi {
    @Headers("Accept: application/json")
    @GET
    suspend fun suggestFrom(@Url url: String): String

    @Headers("Accept: application/json")
    @GET("suggestion/{bucket}/{query}.json")
    suspend fun suggest(
        @Path("bucket") bucket: String,
        @Path(value = "query", encoded = true) encodedQuery: String,
    ): String
}

interface CinemetaApi {
    @Headers("Accept: application/json")
    @GET
    suspend fun fetchMetaFrom(@Url url: String): String

    @Headers("Accept: application/json")
    @GET("meta/{type}/{id}.json")
    suspend fun fetchMeta(
        @Path("type") type: String,
        @Path("id") imdbId: String,
    ): String
}

interface MetaTubeApi {
    @Headers("Accept: application/json")
    @GET
    suspend fun fetchProviders(
        @Url url: String,
        @Header("Authorization") authorization: String?,
    ): String

    @Headers("Accept: application/json")
    @GET
    suspend fun searchMovies(
        @Url url: String,
        @Query("q") query: String,
        @Query("fallback") fallback: Boolean,
        @Header("Authorization") authorization: String?,
    ): String

    @Headers("Accept: application/json")
    @GET
    suspend fun fetchMovieDetail(
        @Url url: String,
        @Query("lazy") lazy: Boolean = true,
        @Header("Authorization") authorization: String?,
    ): String
}
