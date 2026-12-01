-- ZELPX administrator Customer activity list.
-- Reuses existing profiles.customer_account_status fields, the existing
-- admin_set_customer_account_status() RPC, and the existing request guard.
create or replace function public.zelpx_admin_list_customer_activity()
returns table (
  id uuid,
  full_name text,
  email text,
  phone text,
  created_at timestamptz,
  is_blocked boolean,
  block_reason text,
  request_count bigint
)
language plpgsql
stable
security definer
set search_path = public, auth, pg_temp
as $$
begin
  if auth.uid() is null or not exists (
    select 1 from public.profiles p
    where p.id = auth.uid() and p.role = 'admin'
  ) then
    raise exception 'Administrator access required.';
  end if;

  return query
  select
    p.id,
    p.full_name::text,
    u.email::text,
    p.phone::text,
    u.created_at,
    coalesce(p.customer_account_status = 'blocked', false),
    p.customer_block_reason::text,
    (select count(*) from public.service_requests sr where sr.user_id = p.id)
  from public.profiles p
  join auth.users u on u.id = p.id
  where p.role = 'customer'
  order by u.created_at desc;
end;
$$;

revoke all on function public.zelpx_admin_list_customer_activity() from public;
grant execute on function public.zelpx_admin_list_customer_activity() to authenticated;
