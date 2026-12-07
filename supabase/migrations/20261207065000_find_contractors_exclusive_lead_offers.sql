-- Exclusive Find Contractors leads: only the contractor selected by the customer can view and purchase.
alter table public.leads
  add column if not exists selected_contractor_id uuid references public.contractors(id);

create index if not exists leads_selected_contractor_status_idx on public.leads(selected_contractor_id,status) where selected_contractor_id is not null;

create or replace function public.zelpx_can_view_lead(p_lead_id uuid)
returns boolean
language plpgsql stable security definer set search_path to ''
as $function$
declare
  v_contractor_id uuid; v_account_status text; v_home_zip text;
  v_home_lat double precision; v_home_lon double precision; v_radius integer;
  v_lead_zip text; v_lead_lat double precision; v_lead_lon double precision;
  v_selected_contractor_id uuid;
begin
  if auth.uid() is null then return false; end if;
  if not public.zelpx_phone_is_verified_user(auth.uid()) then return false; end if;
  if exists (select 1 from public.profiles p where p.id=auth.uid() and p.role='admin') then return true; end if;
  select c.id,c.verification_status,left(regexp_replace(coalesce(c.service_zip_code,''),'[^0-9]','','g'),5),
         c.service_latitude,c.service_longitude,c.service_radius_miles
    into v_contractor_id,v_account_status,v_home_zip,v_home_lat,v_home_lon,v_radius
  from public.contractors c where c.user_id=auth.uid();
  if v_contractor_id is null or v_account_status is distinct from 'verified' then return false; end if;
  select l.selected_contractor_id,left(regexp_replace(coalesce(l.zip_code,''),'[^0-9]','','g'),5),
         l.service_latitude,l.service_longitude
    into v_selected_contractor_id,v_lead_zip,v_lead_lat,v_lead_lon
  from public.leads l where l.id=p_lead_id and l.status='available';
  if not found then return false; end if;
  if v_selected_contractor_id is not null and v_selected_contractor_id <> v_contractor_id then return false; end if;
  if v_home_zip is distinct from v_lead_zip then
    if v_home_lat is null or v_home_lon is null or v_lead_lat is null or v_lead_lon is null
       or v_radius is null or v_radius<1 then return false; end if;
    if 3958.7613*2*asin(sqrt(least(1::double precision,
       power(sin(radians(v_lead_lat-v_home_lat)/2),2)
       +cos(radians(v_home_lat))*cos(radians(v_lead_lat))
       *power(sin(radians(v_lead_lon-v_home_lon)/2),2))))>v_radius then return false; end if;
  end if;
  return true;
end;
$function$;

create or replace function zelpx_private.public_available_lead_rows()
returns table(
  id uuid, service_category text, zip_code text, service_city text, service_state text,
  price_cents integer, created_at timestamptz, urgency text, project_value_cents integer,
  customer_budget_choice text
)
language sql stable security definer set search_path to ''
as $function$
  select l.id,l.service_category,l.zip_code,l.service_city,l.service_state,
         l.price_cents,l.created_at,l.urgency,l.project_value_cents,l.customer_budget_choice
  from public.leads l
  where l.status='available'::text
    and (
      (auth.uid() is null and l.selected_contractor_id is null)
      or (auth.uid() is not null and public.zelpx_can_view_lead(l.id))
    );
$function$;

create or replace function public.enforce_selected_contractor_lead_purchase()
returns trigger language plpgsql security definer set search_path to ''
as $function$
declare v_selected uuid;
begin
  select selected_contractor_id into v_selected from public.leads where id=new.lead_id for update;
  if v_selected is not null and v_selected <> new.contractor_id then
    raise exception 'This Find Contractors lead was assigned to another contractor.';
  end if;
  return new;
end;
$function$;

drop trigger if exists enforce_selected_contractor_lead_purchase on public.lead_purchases;
create trigger enforce_selected_contractor_lead_purchase
before insert on public.lead_purchases
for each row execute function public.enforce_selected_contractor_lead_purchase();

-- Preserve the current admin publication checks and store the selected contractor on the resulting lead.
create or replace function public.admin_publish_service_request(
  p_request_id uuid, p_zip_code text, p_city text, p_state text, p_urgency text,
  p_price_cents integer, p_service_category text, p_latitude double precision, p_longitude double precision
)
returns uuid language plpgsql security definer set search_path to ''
as $function$
declare
  v_request public.service_requests%rowtype;
  v_customer_name text; v_customer_phone text; v_customer_email text;
  v_category_id uuid; v_profession_id uuid; v_mapping_status text;
  v_lead_id uuid; v_selected_category text; v_contractor_gate jsonb;
begin
  if auth.uid() is null or not exists (select 1 from public.profiles p where p.id=auth.uid() and p.role='admin') then
    raise exception 'Admin permission required';
  end if;
  if p_request_id is null or p_price_cents is null or p_price_cents < 1 then raise exception 'A valid request and positive lead price are required'; end if;
  v_selected_category := nullif(trim(p_service_category), '');
  if v_selected_category is null then raise exception 'Choose a service category before publishing'; end if;
  if coalesce(trim(p_zip_code), '') !~ '^[0-9]{5}(-[0-9]{4})?$'
     or coalesce(trim(p_city), '') = '' or upper(coalesce(trim(p_state), '')) !~ '^[A-Z]{2}$'
     or p_latitude is null or p_longitude is null or p_latitude not between -90 and 90 or p_longitude not between -180 and 180 then
    raise exception 'Enter a valid ZIP code, city, state, and verified ZIP location';
  end if;
  select * into v_request from public.service_requests where id=p_request_id for update;
  if not found then raise exception 'Customer service request not found'; end if;
  if v_request.status <> 'new' or v_request.lead_id is not null then raise exception 'This request has already been processed'; end if;
  if regexp_replace(coalesce(v_request.service_zip_code,''),'[^0-9]','','g') is distinct from regexp_replace(coalesce(p_zip_code,''),'[^0-9]','','g')
     or lower(trim(coalesce(v_request.service_city,''))) is distinct from lower(trim(coalesce(p_city,'')))
     or upper(trim(coalesce(v_request.service_state,''))) is distinct from upper(trim(coalesce(p_state,''))) then
    raise exception 'The ZIP, city, or state differs from the customer-verified address. Update the customer address through the verification flow first';
  end if;
  if v_request.service_latitude is null or v_request.service_longitude is null
     or v_request.service_latitude not between -90 and 90 or v_request.service_longitude not between -180 and 180 then
    raise exception 'The customer request does not have verified location coordinates';
  end if;
  select sc.id,m.profession_id,m.mapping_status into v_category_id,v_profession_id,v_mapping_status
  from public.service_categories sc left join public.service_category_profession_map m on m.category_id=sc.id
  where sc.is_active=true and lower(trim(sc.name))=lower(trim(v_selected_category)) limit 1;
  if v_category_id is null then raise exception 'The selected service category is not active. Choose an active customer service category'; end if;
  if v_mapping_status is distinct from 'mapped' or v_profession_id is null then
    raise exception 'The selected service category has not been professionally classified. Review its exact work scope before publishing';
  end if;
  select nullif(trim(p.full_name),''),nullif(trim(p.phone),''),nullif(trim(u.email),'')
    into v_customer_name,v_customer_phone,v_customer_email
  from public.profiles p left join auth.users u on u.id=p.id where p.id=v_request.user_id;
  if coalesce(v_customer_name,'')='' or coalesce(v_customer_phone,'')='' or coalesce(v_customer_email,'')='' then
    raise exception 'Customer profile is missing name, phone, or email. Ask the customer to complete their profile';
  end if;
  if v_request.source='find_contractor' then
    if v_request.selected_contractor_id is null then raise exception 'Find Contractors request is missing its selected contractor.'; end if;
    select public.zelpx_contractor_lead_purchase_gate(c.id) into v_contractor_gate
    from public.contractors c
    where c.id=v_request.selected_contractor_id and c.verification_status='verified'
      and coalesce(c.account_status,'active')='active'
      and c.contractor_phone_verified_at is not null
      and regexp_replace(coalesce(c.contractor_phone,''),'[^0-9]','','g')
          = regexp_replace(coalesce(c.contractor_phone_verified_number,''),'[^0-9]','','g');
    if v_contractor_gate is null or coalesce((v_contractor_gate->>'allowed')::boolean,false) is not true then
      raise exception 'The selected contractor is not fully verified and eligible to purchase leads.';
    end if;
  end if;
  insert into public.leads(service_category,zip_code,urgency,price_cents,description,work_details,status,
    service_city,service_state,service_latitude,service_longitude,selected_contractor_id)
  values(v_selected_category,trim(v_request.service_zip_code),coalesce(nullif(trim(p_urgency),''),'normal'),
    p_price_cents,v_request.description,v_request.description,'available',trim(v_request.service_city),
    upper(trim(v_request.service_state)),v_request.service_latitude,v_request.service_longitude,
    case when v_request.source='find_contractor' then v_request.selected_contractor_id else null end)
  returning id into v_lead_id;
  insert into public.lead_contacts(lead_id,customer_name,phone,email,street_address,city,state,zip_code)
  values(v_lead_id,v_customer_name,v_customer_phone,v_customer_email,v_request.property_address,
    trim(v_request.service_city),upper(trim(v_request.service_state)),trim(v_request.service_zip_code));
  update public.service_requests set status='published',service_type=v_selected_category,lead_id=v_lead_id,
    price=p_price_cents::numeric/100,admin_verification_status='approved',
    admin_verification_reviewed_by=auth.uid(),admin_verification_reviewed_at=now(),admin_verification_mode='manual'
  where id=p_request_id;
  return v_lead_id;
end;
$function$;

revoke execute on function public.admin_publish_service_request(uuid,text,text,text,text,integer,text,double precision,double precision) from public,anon;
grant execute on function public.admin_publish_service_request(uuid,text,text,text,text,integer,text,double precision,double precision) to authenticated;
