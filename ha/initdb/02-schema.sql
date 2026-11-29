create database erp;
\connect erp
create table items (
  id    bigint primary key,
  name  text not null,
  price int  not null,
  stock int  not null check (stock >= 0)
);
create table orders (
  id         uuid primary key,
  item_id    bigint not null references items(id),
  qty        int not null,
  created_at timestamptz not null default now()
);
insert into items
select g, 'item-' || g, 1000 + (g * 37 % 1000) * 10, 1000000 from generate_series(1, 1000) g;
