-- Wycofanie poziomow alarmu (2026-11-30): szablony 18/20 i typ "pompa awaria"
BEGIN;
UPDATE notification_template SET status_template='<#if currState?starts_with("BŁĄD")>NOK<#elseif currState?starts_with("OK")>OK<#elseif currState?starts_with("ZALEGŁA")>zaległy<#else>##no_notification##</#if>' WHERE id=18;
UPDATE notification_template SET status_template='<#assign code = currState?keep_before(":")?trim><#assign prevCode = ((prevState)!"")?keep_before(":")?trim><#if code == prevCode || !code?matches("[0-9]+")>##no_notification##<#elseif code == "163">uruchomiony<#elseif code == "164">wyłączony<#elseif code == "165">błąd<#elseif code == "166">błąd trwały<#elseif code == "160" || code == "161" || code == "162" || code == "167">##no_notification##<#else>nieznany stan (${currState})</#if>' WHERE id=20;
UPDATE ha_entity SET notify_mobile=false, notify_freq='P100Y', recipient_emails=NULL, notification_template_id=NULL, entity_friendly_name=NULL, entity_type=NULL WHERE entity_id='sensor.garaz_haier_sniffer_current_error_code';
DELETE FROM notification_template WHERE id=21;
COMMIT;
