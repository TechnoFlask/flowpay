<#--
  The frame around every login page. Keycloak's pages call registrationLayout and fill in its parts:
  "header", "form", "socialProviders" and "info". The parameters are Keycloak's too.
-->
<#macro registrationLayout bodyClass="" displayInfo=false displayMessage=true displayRequiredFields=false>
<!DOCTYPE html>
<html lang="${lang}">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="robots" content="noindex, nofollow">
  <title>${title!"FlowPay"}</title>
  <link rel="icon" type="image/svg+xml" href="${url.resourcesPath}/img/favicon.svg">
  <link rel="stylesheet" href="${url.resourcesPath}/css/flowpay.css">
  <@keycloakScripts />
</head>
<body>
  <aside>
    <@home />
    <p class="promise">Get paid without giving out your number.</p>
    <@payment />
  </aside>

  <main id="page-${pageId}">
    <h1><#nested "header"></h1>

    <#if auth?has_content && auth.showUsername() && !auth.showResetCredentials()>
      <#nested "show-username">
      <p class="account">
        <span>${auth.attemptedUsername}</span>
        <a href="${url.loginRestartFlowUrl}">${msg("restartLoginTooltip")}</a>
      </p>
    </#if>

    <#-- An action the app started needs no warning that it must be done. -->
    <#if displayMessage && message?has_content && (message.type != "warning" || !isAppInitiatedAction??)>
      <p class="message message-${message.type}" role="alert">${message.summary}</p>
    </#if>

    <#nested "form">

    <#if auth?has_content && auth.showTryAnotherWayLink()>
      <form action="${url.loginAction}" method="post">
        <button class="button button-quiet" name="tryAnotherWay" value="on">${msg("doTryAnotherWay")}</button>
      </form>
    </#if>

    <#nested "socialProviders">

    <#if displayInfo>
      <div class="info"><#nested "info"></div>
    </#if>
  </main>
</body>
</html>
</#macro>

<#-- The name, linking to our site when Keycloak knows which app the person came from. -->
<#macro home>
  <#if (client.baseUrl)?has_content>
    <a class="home" href="${client.baseUrl}">FlowPay</a>
  <#else>
    <span class="home">FlowPay</span>
  </#if>
</#macro>

<#-- The cheque that the public page follows. -->
<#macro payment>
  <div class="payment" role="img" aria-label="Example: a cheque for ₹500 to calm.mango.04821, signed by Asha.">
    <div class="cheque">
      <p class="amount">₹500.00</p>
      <p>to <span class="handle"><span class="word">calm</span>.<span class="thing">mango</span>.<span class="digits">04821</span></span></p>
      <div class="signed"><p class="signature">Asha</p><p>Signed by Asha</p></div>
    </div>
  </div>
</#macro>

<#-- What Keycloak's own frame loads, without its languages, organizations and dark mode switch. -->
<#macro keycloakScripts>
  <script type="importmap">
    { "imports": { "rfc4648": "${url.resourcesCommonPath}/vendor/rfc4648/rfc4648.js" } }
  </script>
  <#list scripts![] as script>
    <script src="${script}"></script>
  </#list>
  <script type="module" src="${url.resourcesPath}/js/passwordVisibility.js"></script>
  <script type="module">
    <#outputformat "JavaScript">
    import { checkAuthSession, startSessionPolling } from ${(url.resourcesPath + "/js/authChecker.js")?c};

    // Moves this tab on when the person logs in from another one.
    startSessionPolling(${url.ssoLoginInOtherTabsUrl?c});
    <#if authenticationSession??>
    checkAuthSession(${authenticationSession.authSessionIdHash?c});
    </#if>
    </#outputformat>
  </script>
</#macro>
