-- Proving Grounds, Phase 3: spells, zombies, CAMP, blessings.

alter table hero add column spells_known int  not null default 1;
alter table hero add column spell_points text not null default '2,0,0,0,0,0,0';

alter table monster add column waiting boolean not null default false;
alter table monster add column morlis  boolean not null default false;

-- People who message the game bot. Friends can /bless once a day; the owner can /ban them.
create table friend (
    chat_id         bigint primary key,
    name            text        not null,
    banned          boolean     not null default false,
    joined_at       timestamptz not null default now(),
    last_blessed_at timestamptz
);
