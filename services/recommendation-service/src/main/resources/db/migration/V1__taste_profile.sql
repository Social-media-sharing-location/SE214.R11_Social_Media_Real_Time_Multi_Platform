-- SE214-80: recommendation-service owns ONLY derived data (Invariant 8.3-7, D-06): nothing here is an official
-- rating/attribute and nothing is ever written back to post-service. Portable SQL (PostgreSQL + H2 for tests).

-- Canonical aspects: the 12 official attributes (key = attribute id) plus free aspects learned from reviews.
create table canonical_aspect (
    aspect_key varchar(64) primary key,
    label varchar(255) not null,
    label_embedding text,
    official_attribute_id varchar(255)
);

-- One analysis per review; content_hash (sha256 of the text) tells whether it is still current after an edit.
create table review_analysis (
    review_id varchar(255) primary key,
    content_hash varchar(64) not null,
    analyzed_at timestamp with time zone not null,
    provider varchar(32) not null,
    model varchar(128) not null,
    embedding text
);

create table review_aspect (
    id varchar(36) primary key,
    review_id varchar(255) not null references review_analysis(review_id) on delete cascade,
    aspect_key varchar(64) not null references canonical_aspect(aspect_key),
    sentiment double precision not null,
    evidence varchar(1000) not null
);
create index idx_review_aspect_review on review_aspect(review_id);

-- "Không đúng" corrections made by the user on their own profile.
create table user_aspect_override (
    user_id varchar(255) not null,
    aspect_key varchar(64) not null references canonical_aspect(aspect_key),
    hidden boolean not null,
    primary key (user_id, aspect_key)
);

-- Semantic taste vector (decay-weighted mean of review embeddings); kept for later recommendation stories.
create table user_taste_vector (
    user_id varchar(255) primary key,
    vector text not null,
    review_count integer not null,
    computed_at timestamp with time zone not null
);
