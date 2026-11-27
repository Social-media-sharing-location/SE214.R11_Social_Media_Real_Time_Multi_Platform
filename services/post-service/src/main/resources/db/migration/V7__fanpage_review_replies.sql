-- SE214-42 (BR-10, BR-17, AT-34): Official Fanpage replies on Place REVIEW posts.
create table fanpage_review_replies (
    id varchar(255) primary key,
    review_post_id varchar(255) not null references review_data(post_id) on delete cascade,
    place_id varchar(255) not null references places(id),
    fanpage_id varchar(255) not null,
    fanpage_name varchar(255),
    responder_user_id varchar(255) not null,
    content text not null,
    created_at timestamp with time zone not null default current_timestamp,
    updated_at timestamp with time zone not null default current_timestamp,
    constraint ck_fanpage_review_reply_content check (char_length(btrim(content)) between 1 and 2000)
);

create index idx_fanpage_review_replies_review on fanpage_review_replies(review_post_id, created_at asc, id asc);
create index idx_fanpage_review_replies_place on fanpage_review_replies(place_id, created_at desc);
