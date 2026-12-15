/*
 * Picks up the current CSRF token just before a settings form is submitted.
 *
 * Before the fix in Openfire 5.1.3, the plugin dispatcher gave the session a new token on every request to any plugin,
 * so a form's token went stale when anything else called the plugin in the meantime (for example the Monitoring
 * dashboard, open in another tab, which polls every 10 seconds). This script fetches the form's own page with a GET
 * (which changes nothing), reads the token from the returned form and submits with that. On Openfire versions where the
 * token does not change, the token it reads is the one already in the form.
 *
 * If the page cannot be fetched the form is submitted as it is, and the server shows its error message if the token is
 * no longer valid.
 */
(function () {
    'use strict';

    var TIMEOUT_MILLISECONDS = 5000;

    function tokenFields(root) {
        return root.querySelectorAll('input[name="csrf"]');
    }

    // The token of the form on the fetched page that has the same action as the form being submitted (or, failing
    // that, of the first form on that page that has one).
    function currentToken(form, html) {
        var page = new DOMParser().parseFromString(html, 'text/html');
        var action = form.getAttribute('action');
        var fallback = null;
        var forms = page.querySelectorAll('form');
        for (var i = 0; i < forms.length; i++) {
            var field = tokenFields(forms[i])[0];
            if (!field || !field.value) {
                continue;
            }
            if (forms[i].getAttribute('action') === action) {
                return field.value;
            }
            if (fallback === null) {
                fallback = field.value;
            }
        }
        return fallback;
    }

    function pageAddress(form) {
        var url = new URL(form.action, window.location.href);
        url.search = '';
        url.hash = '';
        return url.href;
    }

    function fetchToken(form) {
        var controller = typeof AbortController === 'function' ? new AbortController() : null;
        var timer = controller ? window.setTimeout(function () { controller.abort(); }, TIMEOUT_MILLISECONDS) : null;
        return fetch(pageAddress(form), {
            method: 'GET',
            credentials: 'same-origin',
            cache: 'no-store',
            headers: { 'Accept': 'text/html' },
            signal: controller ? controller.signal : undefined
        }).then(function (response) {
            return response.ok ? response.text() : null;
        }).then(function (html) {
            return html === null ? null : currentToken(form, html);
        }).catch(function () {
            return null;
        }).then(function (token) {
            if (timer !== null) {
                window.clearTimeout(timer);
            }
            return token;
        });
    }

    document.addEventListener('submit', function (event) {
        var form = event.target;
        if (!(form instanceof HTMLFormElement) || tokenFields(form).length === 0) {
            return;
        }
        if (form.dataset.csrfPickedUp === 'true') {
            // The submission this script started once it had the token: let it through.
            delete form.dataset.csrfPickedUp;
            return;
        }
        event.preventDefault();
        if (form.dataset.csrfPickingUp === 'true') {
            return;
        }
        form.dataset.csrfPickingUp = 'true';
        var submitter = event.submitter || undefined;
        fetchToken(form).then(function (token) {
            if (token) {
                tokenFields(form).forEach(function (field) { field.value = token; });
            }
            delete form.dataset.csrfPickingUp;
            form.dataset.csrfPickedUp = 'true';
            if (typeof form.requestSubmit === 'function') {
                // Keeps the name and value of the button that was clicked, which the pages use to tell the actions apart.
                form.requestSubmit(submitter);
                // The submit event has fired by now; do not leave the flag behind if the browser did not submit.
                delete form.dataset.csrfPickedUp;
            } else {
                form.submit();
            }
        });
    });
})();
