-- MIDAR Admin: Secure Revenue Summary RPC & Migration
-- Safely aggregates approved monthly and annual revenue avoiding duplicates and QA test data.

CREATE OR REPLACE FUNCTION public.get_admin_revenue_summary()
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_uid uuid := auth.uid();
    v_monthly_count int := 0;
    v_monthly_total numeric := 0;
    v_annual_count int := 0;
    v_annual_total numeric := 0;
    v_total_count int := 0;
    v_total_amount numeric := 0;
BEGIN
    IF v_uid IS NULL OR NOT public.is_admin() THEN
        RAISE EXCEPTION 'Unauthorized: active admin session required' USING ERRCODE = '42501';
    END IF;

    -- Aggregate from approved subscription payment requests & subscription requests
    -- excluding QA organizations and free/rejected/pending requests.
    SELECT
        coalesce(sum(CASE WHEN lower(coalesce(billing_period, 'monthly')) IN ('monthly', 'month', 'شهري') THEN 1 ELSE 0 END), 0),
        coalesce(sum(CASE WHEN lower(coalesce(billing_period, 'monthly')) IN ('monthly', 'month', 'شهري') THEN amount ELSE 0 END), 0),
        coalesce(sum(CASE WHEN lower(coalesce(billing_period, 'monthly')) NOT IN ('monthly', 'month', 'شهري') THEN 1 ELSE 0 END), 0),
        coalesce(sum(CASE WHEN lower(coalesce(billing_period, 'monthly')) NOT IN ('monthly', 'month', 'شهري') THEN amount ELSE 0 END), 0)
    INTO v_monthly_count, v_monthly_total, v_annual_count, v_annual_total
    FROM (
        SELECT DISTINCT ON (coalesce(teacher_id, id::text))
            amount,
            billing_period
        FROM public.subscription_payment_requests
        WHERE lower(coalesce(status, '')) IN ('approved', 'accepted', 'confirmed', 'paid', 'معتمد', 'مقبول')
          AND amount > 0
          AND (organization_id IS NULL OR organization_id NOT IN (
              SELECT id FROM public.organizations WHERE coalesce(is_qa, false) = true
          ))
        ORDER BY coalesce(teacher_id, id::text), created_at DESC
    ) sub;

    v_total_count := v_monthly_count + v_annual_count;
    v_total_amount := v_monthly_total + v_annual_total;

    RETURN jsonb_build_object(
        'monthly', jsonb_build_object(
            'count', v_monthly_count,
            'total', v_monthly_total
        ),
        'annual', jsonb_build_object(
            'count', v_annual_count,
            'total', v_annual_total
        ),
        'total', jsonb_build_object(
            'count', v_total_count,
            'total', v_total_amount
        )
    );
END;
$$;

REVOKE ALL ON FUNCTION public.get_admin_revenue_summary() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_admin_revenue_summary() TO authenticated;
