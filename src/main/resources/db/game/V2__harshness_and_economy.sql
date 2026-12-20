-- Proving Grounds, Phase 2: harshness and economy.

alter table hero add column status_since    timestamptz;
alter table hero add column curses          int     not null default 0;
alter table hero add column stunned         boolean not null default false;
alter table hero add column temple_attempts int     not null default 0;

-- The loot table: real rewards, managed with /wishlist.
create table wishlist_item (
    id     bigserial primary key,
    name   text    not null,
    rarity text    not null,   -- COMMON, UNCOMMON, RARE, LEGENDARY
    active boolean not null default true
);

-- Everything that ever dropped or was bought. Held items are UNIDENTIFIED or IDENTIFIED.
create table item (
    id               bigint primary key,
    hero_id          bigint      not null,
    rarity           text        not null,
    class_label      text        not null,   -- ?POTION, ?SCROLL, ?RING, ?STAFF
    wishlist_item_id bigint,
    name             text        not null,
    cursed           boolean     not null,
    state            text        not null,   -- UNIDENTIFIED, IDENTIFIED, CURSED, USED, SOLD
    found_at         timestamptz not null,
    source           text
);
create index item_hero on item (hero_id);

-- Alignment: every act that moved it, summed over the last 30 days.
create table alignment_event (
    id      bigserial primary key,
    hero_id bigint      not null,
    task_id text,
    kind    text        not null,   -- on_time, late, rescheduled, date_removed, abandoned
    points  int         not null,
    at      timestamptz not null
);
create index alignment_event_at on alignment_event (at);

-- Heroes who were LOST. Survives everything.
create table hall_of_fallen (
    hero_id   bigint primary key,
    epitaph   jsonb       not null,
    fallen_at timestamptz not null
);
