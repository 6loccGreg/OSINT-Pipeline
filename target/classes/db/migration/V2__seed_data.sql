-- Seed script with 15 sample signals and gazetteer places
INSERT INTO source_channel (telegram_channel_id, username, title, language, country_code, affiliation, reliability_grade)
VALUES 
(-100123456789, 'mil_informant', 'Military Informant', 'ru', 'RU', 'MILITARY_BLOGGER', 'B'),
(-100987654321, 'reuters_world', 'Reuters World News', 'en', 'GB', 'NEWS_AGENCY', 'A');

INSERT INTO place (name, place_type, country_code, geonames_id, geom)
VALUES 
('Kharkiv', 'SETTLEMENT', 'UA', 706483, ST_SetSRID(ST_MakePoint(36.2304, 49.9935), 4326)::geography),
('Kyiv', 'SETTLEMENT', 'UA', 703448, ST_SetSRID(ST_MakePoint(30.5234, 50.4501), 4326)::geography),
('Moscow', 'SETTLEMENT', 'RU', 524901, ST_SetSRID(ST_MakePoint(37.6173, 55.7558), 4326)::geography);

INSERT INTO entity (type, canonical_name, description, country_code)
VALUES 
('GOVERNMENT_BODY', 'Russian Ministry of Defense', 'MoD of Russian Federation', 'RU'),
('PERSON', 'Valery Zaluzhny', 'Ukrainian military commander', 'UA');

INSERT INTO entity_alias (entity_id, alias, language)
VALUES 
(1, 'Минобороны РФ', 'ru'),
(1, 'Russian MoD', 'en'),
(2, 'Valery Zaluzhny', 'en'),
(2, 'Залужний', 'uk'),
(2, 'Zaluzhny', 'en');

-- Insert 15 sample signals
INSERT INTO signal (source_channel_id, telegram_message_id, message_date, raw_text, language, content_hash, has_media, status)
VALUES 
(1, 101, now() - interval '14 hours', 'Минобороны РФ сообщило о поражении склада в Харьков', 'ru', repeat('a', 64), false, 'NEW'),
(1, 102, now() - interval '13 hours', 'Тяжелые бои на Купянском направлении', 'ru', repeat('b', 64), true, 'NEW'),
(1, 103, now() - interval '12 hours', 'Взрывы в Киевской области', 'ru', repeat('c', 64), false, 'NEW'),
(1, 104, now() - interval '11 hours', 'Работа ПВО в Москве', 'ru', repeat('d', 64), false, 'NEW'),
(1, 105, now() - interval '10 hours', 'Сводка с фронта за сутки', 'ru', repeat('e', 64), true, 'NEW'),
(1, 106, now() - interval '9 hours', 'Переброска техники на север', 'ru', repeat('f', 64), false, 'NEW'),
(1, 107, now() - interval '8 hours', 'Ракетный удар по объекту инфраструктуры', 'ru', repeat('1', 64), false, 'NEW'),
(1, 108, now() - interval '7 hours', 'Сообщение о воздушной тревоге', 'ru', repeat('2', 64), false, 'NEW'),
(1, 109, now() - interval '6 hours', 'Заявление официального представителя', 'ru', repeat('3', 64), false, 'NEW'),
(1, 110, now() - interval '5 hours', 'Ночной обстрел приграничных районов', 'ru', repeat('4', 64), true, 'NEW'),
(2, 201, now() - interval '4 hours', 'Global markets react to new developments', 'en', repeat('5', 64), false, 'NEW'),
(2, 202, now() - interval '3 hours', 'Diplomatic talks scheduled in Geneva', 'en', repeat('6', 64), false, 'NEW'),
(2, 203, now() - interval '2 hours', 'Sanctions package adopted by coalition', 'en', repeat('7', 64), false, 'NEW'),
(2, 204, now() - interval '1 hour', 'Humanitarian aid convoy reaches destination', 'en', repeat('8', 64), false, 'NEW'),
(2, 205, now(), 'Security council convenes emergency session', 'en', repeat('9', 64), false, 'NEW');
