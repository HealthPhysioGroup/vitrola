-- Vitrola: prepara o banco no Supabase.
-- Cole tudo no "SQL Editor" do seu projeto e clique em "Run". Pode rodar mais de uma vez.

create table if not exists public.tracks (
  id uuid primary key,
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  title text not null,
  artist text default '',
  album text default '',
  duration double precision default 0,
  size bigint default 0,
  audio_path text not null,
  cover_path text,
  color text,
  liked boolean default false,
  added_at bigint not null
);

create table if not exists public.playlists (
  id uuid primary key,
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  name text not null,
  tracks jsonb not null default '[]',
  created_at bigint not null
);

alter table public.tracks enable row level security;
alter table public.playlists enable row level security;
grant select, insert, update, delete on public.tracks, public.playlists to authenticated;

-- Cada pessoa só vê e altera as próprias músicas e playlists
drop policy if exists "dono" on public.tracks;
create policy "dono" on public.tracks for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
drop policy if exists "dono" on public.playlists;
create policy "dono" on public.playlists for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());

-- Pasta privada para os arquivos (até 50 MB por arquivo)
insert into storage.buckets (id, name, public, file_size_limit)
values ('music', 'music', false, 52428800)
on conflict (id) do nothing;

drop policy if exists "vitrola ler" on storage.objects;
create policy "vitrola ler" on storage.objects for select to authenticated
  using (bucket_id = 'music' and (storage.foldername(name))[1] = auth.uid()::text);
drop policy if exists "vitrola enviar" on storage.objects;
create policy "vitrola enviar" on storage.objects for insert to authenticated
  with check (bucket_id = 'music' and (storage.foldername(name))[1] = auth.uid()::text);
drop policy if exists "vitrola trocar" on storage.objects;
create policy "vitrola trocar" on storage.objects for update to authenticated
  using (bucket_id = 'music' and (storage.foldername(name))[1] = auth.uid()::text);
drop policy if exists "vitrola apagar" on storage.objects;
create policy "vitrola apagar" on storage.objects for delete to authenticated
  using (bucket_id = 'music' and (storage.foldername(name))[1] = auth.uid()::text);
