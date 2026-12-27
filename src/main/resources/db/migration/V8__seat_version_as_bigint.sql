-- Every other table keeps its optimistic lock version as BIGINT NOT NULL, and so do the entities.
ALTER TABLE seats
    ALTER COLUMN version TYPE BIGINT,
    ALTER COLUMN version SET NOT NULL;
