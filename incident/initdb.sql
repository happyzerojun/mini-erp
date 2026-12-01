CREATE TABLE items (id int primary key, name text not null, base_price numeric not null);
INSERT INTO items SELECT g, '품목 ' || g, 1000 + g * 10 FROM generate_series(1, 100) g;
