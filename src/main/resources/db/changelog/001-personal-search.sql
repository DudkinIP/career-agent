CREATE TABLE search_profile (
    id VARCHAR(36) PRIMARY KEY,
    revision BIGINT NOT NULL,
    confirmed BOOLEAN NOT NULL,
    data_json TEXT NOT NULL,
    messages_json TEXT NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL
);

CREATE TABLE vacancy (
    id VARCHAR(64) PRIMARY KEY,
    url TEXT NOT NULL,
    content TEXT NOT NULL,
    fetched_at VARCHAR(40) NOT NULL
);

CREATE TABLE recommendation (
    id VARCHAR(36) PRIMARY KEY,
    profile_id VARCHAR(36) NOT NULL REFERENCES search_profile(id),
    vacancy_id VARCHAR(64) NOT NULL REFERENCES vacancy(id),
    profile_revision BIGINT NOT NULL,
    analysis_json TEXT NOT NULL,
    fetched_at VARCHAR(40) NOT NULL,
    needs_review BOOLEAN NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    UNIQUE (profile_id, vacancy_id)
);

CREATE TABLE search_run (
    id VARCHAR(36) PRIMARY KEY,
    profile_id VARCHAR(36) NOT NULL REFERENCES search_profile(id),
    profile_revision BIGINT NOT NULL,
    report_json TEXT NOT NULL,
    created_at VARCHAR(40) NOT NULL
);

CREATE INDEX search_run_profile_idx ON search_run(profile_id, created_at);
