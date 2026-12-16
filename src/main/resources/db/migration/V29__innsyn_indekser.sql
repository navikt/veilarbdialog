-- flyway:nonTransactional
create index concurrently if not exists min_side_varsel_foedselsnummer_idx
    on min_side_varsel (foedselsnummer);

create index concurrently if not exists kladd_aktor_id_idx
    on kladd (aktor_id);

create index concurrently if not exists paragraf8varsel_aktorid_idx
    on paragraf8varsel (aktorid);
