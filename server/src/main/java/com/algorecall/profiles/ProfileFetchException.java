package com.algorecall.profiles;

import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.server.ResponseStatusException;

/**
 * A coding site could not be read (network error, HTTP 403/429, unexpected payload). Surfaces as
 * 502 Bad Gateway with a message that is safe to show to the user (it never contains cookies).
 */
public class ProfileFetchException extends ResponseStatusException {

    public ProfileFetchException(String message) {
        super(HttpStatus.BAD_GATEWAY, message);
    }

    /** User-facing message. */
    public String userMessage() {
        return getReason();
    }

    /** Maps a RestTemplate failure to a clear, user-facing error. */
    public static ProfileFetchException from(String site, Exception e) {
        if (e instanceof ProfileFetchException pfe) return pfe;
        if (e instanceof HttpStatusCodeException http) {
            int code = http.getStatusCode().value();
            if (code == 403) {
                return new ProfileFetchException(site + " refused the request (HTTP 403). It may be blocking "
                        + "automated requests right now; try again later.");
            }
            if (code == 429) {
                return new ProfileFetchException(site + " is rate-limiting requests (HTTP 429); try again in a few minutes.");
            }
            return new ProfileFetchException(site + " returned HTTP " + code + ".");
        }
        if (e instanceof ResourceAccessException) {
            return new ProfileFetchException(site + " could not be reached (network error or timeout).");
        }
        return new ProfileFetchException("Unexpected response from " + site + ".");
    }
}
