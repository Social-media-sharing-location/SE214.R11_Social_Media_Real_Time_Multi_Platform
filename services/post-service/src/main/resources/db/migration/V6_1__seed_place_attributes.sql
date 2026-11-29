-- SE214-33: Seed the 12 official SRS v1.4 §6.1 (D-04, BR-31) category-attribute definitions
-- across the 3 MVP categories (4 per category). Idempotent on re-run.
insert into attribute_definitions (id, name) values
    ('drink-quality', 'Chất lượng đồ uống'),
    ('quiet-space', 'Không gian yên tĩnh'),
    ('study-work-friendly', 'Phù hợp học tập/làm việc'),
    ('service-quality', 'Chất lượng phục vụ'),
    ('food-quality', 'Chất lượng món ăn'),
    ('hygiene', 'Vệ sinh'),
    ('comfortable-space', 'Không gian thoải mái'),
    ('staff-attitude', 'Thái độ nhân viên'),
    ('style-variety', 'Đa dạng mẫu mã'),
    ('value-for-money', 'Tương xứng giá – chất lượng'),
    ('fitting-room', 'Trải nghiệm phòng thử'),
    ('fashion-staff-attitude', 'Thái độ nhân viên')
on conflict (id) do nothing;

insert into category_attributes (category_id, attribute_id) values
    ('cafe', 'drink-quality'),
    ('cafe', 'quiet-space'),
    ('cafe', 'study-work-friendly'),
    ('cafe', 'service-quality'),
    ('restaurant-food', 'food-quality'),
    ('restaurant-food', 'hygiene'),
    ('restaurant-food', 'comfortable-space'),
    ('restaurant-food', 'staff-attitude'),
    ('fashion-store', 'style-variety'),
    ('fashion-store', 'value-for-money'),
    ('fashion-store', 'fitting-room'),
    ('fashion-store', 'fashion-staff-attitude')
on conflict (category_id, attribute_id) do nothing;
