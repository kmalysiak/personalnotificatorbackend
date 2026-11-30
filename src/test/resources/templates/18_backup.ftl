<#if currState?starts_with("BŁĄD")><#assign level="error">NOK<#elseif currState?starts_with("OK")>OK<#elseif currState?starts_with("ZALEGŁA")>zaległy<#else>##no_notification##</#if>
