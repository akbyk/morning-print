-- Proving Grounds, Phase 1: the core loop.
-- Times are timestamptz; local days (Europe/Istanbul) are plain dates.

create sequence hero_id_seq;

-- The character. "hero" because CHARACTER is an SQL keyword.
create table hero (
    id                       bigint primary key,
    name                     text        not null,
    status                   text        not null,   -- ALIVE, DEAD, ASHES, LOST
    mode                     text        not null,   -- HARDCORE, SOFTCORE
    level                    int         not null,
    xp                       int         not null,
    hp                       int         not null,
    gold                     int         not null,
    alignment_score          int         not null default 0,
    created_at               timestamptz not null,
    died_at                  timestamptz,
    cause_of_death           text,
    last_rest_at             timestamptz,
    kills_since_rest         int         not null default 0,
    gold_since_rest          int         not null default 0,
    xp_since_rest            int         not null default 0,
    quests_since_rest        int         not null default 0,
    dated_quests_since_rest  int         not null default 0,
    dated_on_time_since_rest int         not null default 0,
    pending_luck             int         not null default 0,
    total_kills              int         not null default 0,
    total_completions        int         not null default 0,
    titles                   text        not null default ''
);

create table hero_stat (
    hero_id            bigint not null references hero (id),
    stat               text   not null,
    value              int    not null,
    stat_xp_since_rest int    not null default 0,
    primary key (hero_id, stat)
);

-- One row per Dungeon calendar event that ever became a monster.
create table monster (
    id            bigint primary key,
    event_id      text        not null unique,
    title         text        not null,
    type          text        not null,
    size          text        not null,
    max_hp        int         not null,
    hp            int         not null,
    spawn_at      timestamptz not null,
    arrive_at     timestamptz not null,
    identified_at timestamptz,
    status        text        not null,   -- PENDING, UNSEEN, ACTIVE, SLAIN, STRUCK, FLED, GONE
    move_count    int         not null default 0,
    pinned        boolean     not null default false,
    ended_at      timestamptz,
    slain_by      text
);

-- Every credited Todoist completion. The primary key is the anti-cheat: one credit per occurrence.
create table completion (
    task_id           text        not null,
    occurrence_key    text        not null,
    completed_at      timestamptz not null,
    content           text        not null,
    kind              text        not null,   -- daily, quest, chain
    stat              text,                   -- null when no character was alive
    xp                int         not null,
    gold              int         not null,
    damage            int         not null,
    target_monster_id bigint,
    hero_id           bigint,
    primary key (task_id, occurrence_key)
);
create index completion_time on completion (completed_at);

create table murphy_log (
    day         date primary key,
    completions int     not null,
    slain       boolean not null
);

create table keyword_rule (
    id     serial primary key,
    word   text    not null unique,
    stat   text    not null,
    taught boolean not null default false
);

create table checkpoint (
    name  text primary key,
    value text
);

-- Append-only log of everything that happened: feeds the digest, the bestiary and debugging.
create table game_event (
    id      bigserial primary key,
    type    text        not null,
    payload jsonb       not null,
    at      timestamptz not null,
    logged  timestamptz not null default now()
);
create index game_event_at on game_event (at);

-- The print outbox. Jobs made in quiet hours wait until release_after.
create table print_job (
    id            bigserial primary key,
    type          text        not null,
    payload       jsonb       not null,
    image         bytea       not null,   -- the rendered slip (PNG)
    created_at    timestamptz not null,
    release_after timestamptz not null,
    published_at  timestamptz
);
create index print_job_pending on print_job (release_after) where published_at is null;

-- Telegram retries webhooks; each update is handled once.
create table telegram_update (
    update_id   bigint primary key,
    received_at timestamptz not null default now()
);

-- Which digest line is which completion, so a reply can move its stat XP.
create table digest_line (
    message_id     bigint not null,
    line_no        int    not null,
    completion_key text   not null,
    primary key (message_id, line_no)
);

-- Starting keyword rules from the spec (case-insensitive, Turkish and English). /teach adds more.
insert into keyword_rule (word, stat) values
    ('gym', 'VITALITY'), ('spor', 'VITALITY'), ('workout', 'VITALITY'), ('antrenman', 'VITALITY'),
    ('run', 'VITALITY'), ('koşu', 'VITALITY'), ('walk', 'VITALITY'), ('yürüyüş', 'VITALITY'),
    ('hike', 'VITALITY'), ('sleep', 'VITALITY'), ('uyku', 'VITALITY'), ('stretch', 'VITALITY'),
    ('laundry', 'STRENGTH'), ('çamaşır', 'STRENGTH'), ('clean', 'STRENGTH'), ('temizlik', 'STRENGTH'),
    ('market', 'STRENGTH'), ('shopping', 'STRENGTH'), ('bill', 'STRENGTH'), ('fatura', 'STRENGTH'),
    ('kargo', 'STRENGTH'), ('errand', 'STRENGTH'),
    ('call', 'CHA'), ('ara', 'CHA'), ('mail', 'CHA'), ('meeting', 'CHA'), ('toplantı', 'CHA'),
    ('network', 'CHA'), ('linkedin', 'CHA'), ('interview', 'CHA'), ('mülakat', 'CHA'),
    ('scout', 'CHA'), ('izci', 'CHA'),
    ('code', 'IQ'), ('kod', 'IQ'), ('bug', 'IQ'), ('deploy', 'IQ'), ('study', 'IQ'), ('ders', 'IQ'),
    ('ödev', 'IQ'), ('homework', 'IQ'), ('spring', 'IQ'), ('esp32', 'IQ');
