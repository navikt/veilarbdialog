create table siste_dialoghendelse_sendt (
    aktorid     varchar  primary key,
    sendt       timestamp  not null default current_timestamp
);
