-- SE214-77: Canonical place price levels and urban areas catalog.
create table areas (
    id varchar(255) primary key,
    name varchar(255) not null,
    city varchar(255) not null,
    display_order integer not null default 0,
    created_at timestamp with time zone not null default current_timestamp
);

insert into areas (id, name, city, display_order) values
    ('hcm-quan-1', 'Quận 1', 'TP.HCM', 1),
    ('hcm-quan-3', 'Quận 3', 'TP.HCM', 2),
    ('hcm-quan-5', 'Quận 5', 'TP.HCM', 3),
    ('hcm-quan-10', 'Quận 10', 'TP.HCM', 4),
    ('hcm-binh-thanh', 'Bình Thạnh', 'TP.HCM', 5),
    ('hcm-phu-nhuan', 'Phú Nhuận', 'TP.HCM', 6),
    ('hcm-thu-duc', 'TP. Thủ Đức', 'TP.HCM', 7),
    ('hn-hoan-kiem', 'Hoàn Kiếm', 'Hà Nội', 8),
    ('hn-hai-ba-trung', 'Hai Bà Trưng', 'Hà Nội', 9),
    ('hn-dong-da', 'Đống Đa', 'Hà Nội', 10),
    ('hn-cau-giay', 'Cầu Giấy', 'Hà Nội', 11),
    ('dl-da-lat', 'TP. Đà Lạt', 'Lâm Đồng', 12),
    ('dn-hai-chau', 'Hải Châu', 'Đà Nẵng', 13)
on conflict (id) do nothing;

alter table places
    add column price_level varchar(32),
    add column area_id varchar(255) references areas(id),
    add constraint ck_places_price_level check (
        price_level is null or price_level in ('BUDGET', 'MODERATE', 'UPSCALE', 'LUXURY')
    );

create index idx_places_price_area
    on places(price_level, area_id)
    where record_status = 'ACTIVE';
