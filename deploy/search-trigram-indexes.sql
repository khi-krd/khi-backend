-- Trigram indexes powering /api/v1/search.
--
-- Every search query is `lower(col) LIKE '%q%'` — a leading wildcard, so a
-- plain btree never engages. pg_trgm GIN indexes make those patterns
-- index-assisted. ddl-auto=update never touches them.
--
-- Run each statement separately (CONCURRENTLY refuses a transaction block):
--   docker exec khi-postgres-1 psql -U khi -d khi_web_db -c "..."
-- or feed the whole file — psql runs statements one transaction each:
--   docker exec -i khi-postgres-1 psql -U khi -d khi_web_db -v ON_ERROR_STOP=1 < deploy/search-trigram-indexes.sql

CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ─── parent tables: one multi-column GIN covering the searched text ────────
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_news_trgm ON news USING gin (
    lower(title_ckb) gin_trgm_ops, lower(title_kmr) gin_trgm_ops,
    lower(description_ckb) gin_trgm_ops, lower(description_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_projects_trgm ON projects USING gin (
    lower(title_ckb) gin_trgm_ops, lower(title_kmr) gin_trgm_ops,
    lower(description_ckb) gin_trgm_ops, lower(description_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_videos_trgm ON videos USING gin (
    lower(title_ckb) gin_trgm_ops, lower(title_kmr) gin_trgm_ops,
    lower(description_ckb) gin_trgm_ops, lower(description_kmr) gin_trgm_ops,
    lower(director_ckb) gin_trgm_ops, lower(director_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_writings_trgm ON writings USING gin (
    lower(title_ckb) gin_trgm_ops, lower(title_kmr) gin_trgm_ops,
    lower(description_ckb) gin_trgm_ops, lower(description_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_sound_tracks_trgm ON sound_tracks USING gin (
    lower(title_ckb) gin_trgm_ops, lower(title_kmr) gin_trgm_ops,
    lower(description_ckb) gin_trgm_ops, lower(description_kmr) gin_trgm_ops,
    lower(album_name) gin_trgm_ops, lower(terms) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_image_collections_trgm ON image_collections USING gin (
    lower(title_ckb) gin_trgm_ops, lower(title_kmr) gin_trgm_ops,
    lower(description_ckb) gin_trgm_ops, lower(description_kmr) gin_trgm_ops,
    lower(collected_by_ckb) gin_trgm_ops, lower(collected_by_kmr) gin_trgm_ops,
    lower(location_ckb) gin_trgm_ops, lower(location_kmr) gin_trgm_ops);

-- ─── element-collection tables: one index per searched column ─────────────
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_news_tags_ckb_trgm     ON news_tags_ckb     USING gin (lower(tag_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_news_tags_kmr_trgm     ON news_tags_kmr     USING gin (lower(tag_kmr) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_news_keywords_ckb_trgm ON news_keywords_ckb USING gin (lower(keyword_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_news_keywords_kmr_trgm ON news_keywords_kmr USING gin (lower(keyword_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_video_tags_ckb_trgm     ON video_tags_ckb     USING gin (lower(tag_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_video_tags_kmr_trgm     ON video_tags_kmr     USING gin (lower(tag_kmr) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_video_keywords_ckb_trgm ON video_keywords_ckb USING gin (lower(keyword_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_video_keywords_kmr_trgm ON video_keywords_kmr USING gin (lower(keyword_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_writing_tags_ckb_trgm     ON writing_tags_ckb     USING gin (lower(tag_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_writing_tags_kmr_trgm     ON writing_tags_kmr     USING gin (lower(tag_kmr) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_writing_keywords_ckb_trgm ON writing_keywords_ckb USING gin (lower(keyword_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_writing_keywords_kmr_trgm ON writing_keywords_kmr USING gin (lower(keyword_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_sound_tags_ckb_trgm     ON sound_track_tags_ckb     USING gin (lower(tag_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_sound_tags_kmr_trgm     ON sound_track_tags_kmr     USING gin (lower(tag_kmr) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_sound_keywords_ckb_trgm ON sound_track_keywords_ckb USING gin (lower(keyword_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_sound_keywords_kmr_trgm ON sound_track_keywords_kmr USING gin (lower(keyword_kmr) gin_trgm_ops);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_image_tags_ckb_trgm     ON image_tags_ckb     USING gin (lower(tag_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_image_tags_kmr_trgm     ON image_tags_kmr     USING gin (lower(tag_kmr) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_image_keywords_ckb_trgm ON image_keywords_ckb USING gin (lower(keyword_ckb) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_image_keywords_kmr_trgm ON image_keywords_kmr USING gin (lower(keyword_kmr) gin_trgm_ops);

-- ─── lookup / join tables ─────────────────────────────────────────────────
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_project_tags_trgm     ON project_tags     USING gin (lower(name) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_project_keywords_trgm ON project_keywords USING gin (lower(name) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_topics_trgm           ON publishment_topics USING gin (lower(name_ckb) gin_trgm_ops, lower(name_kmr) gin_trgm_ops);
CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_writing_persons_trgm  ON writing_persons  USING gin (
    lower(name_ckb) gin_trgm_ops, lower(name_kmr) gin_trgm_ops,
    lower(nickname_ckb) gin_trgm_ops, lower(nickname_kmr) gin_trgm_ops);

ANALYZE news;
ANALYZE projects;
ANALYZE videos;
ANALYZE writings;
ANALYZE sound_tracks;
ANALYZE image_collections;
