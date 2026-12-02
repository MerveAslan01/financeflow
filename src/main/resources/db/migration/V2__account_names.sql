alter table account add column name varchar(80) not null default 'Unnamed account';
alter table account alter column name drop default;
