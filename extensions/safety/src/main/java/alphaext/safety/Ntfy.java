package alphaext.safety;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;

/**
 * Messages to the rider's contact through ntfy (ntfy.sh): no account; anyone who knows the topic can read it, so
 * the topic is a long random name. Alerts go to the topic, live positions to the topic plus {@link #TRACK}, which
 * the tracking page reads and the contact doesn't subscribe to.
 */
final class Ntfy {
    static final String SERVER = "https://ntfy.sh/";
    static final String TRACK = "-track";
    private static final String ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789";

    /** ntfy priorities. */
    static final int MIN = 1;
    static final int LOW = 2;
    static final int HIGH = 4;
    static final int URGENT = 5;

    private Ntfy() {}

    static String newTopic(SecureRandom random) {
        StringBuilder topic = new StringBuilder("ride-");
        for (int i = 0; i < 20; i++) topic.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return topic.toString();
    }

    static boolean validTopic(String topic) {
        return topic != null && topic.matches("[A-Za-z0-9_-]{8,64}");
    }

    static final class Message {
        final String topic;
        final String title;
        final String body;
        final int priority;
        final String tag;
        final String click;

        Message(String topic, String title, String body, int priority, String tag, String click) {
            this.topic = topic;
            this.title = title;
            this.body = body;
            this.priority = priority;
            this.tag = tag;
            this.click = click;
        }

        /** ntfy's JSON publishing format, POSTed to {@link #SERVER}. */
        byte[] json() {
            try {
                JSONObject o = new JSONObject();
                o.put("topic", topic);
                o.put("message", body);
                if (title != null) o.put("title", title);
                o.put("priority", priority);
                if (tag != null) o.put("tags", new JSONArray().put(tag));
                if (click != null) o.put("click", click);
                return o.toString().getBytes(StandardCharsets.UTF_8);
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /**
     * A batch of positions for the tracking page: {"v":1,"s":ride start,"p":[[epoch seconds, lat, lon], ...]}, times
     * in epoch seconds. The ride's start comes with every batch because "Ride started" can reach ntfy late.
     */
    static Message positions(String topic, long rideStart, List<Track.Point> points) {
        StringBuilder body = new StringBuilder("{\"v\":1,\"s\":" + rideStart + ",\"p\":[");
        for (int i = 0; i < points.size(); i++) {
            Track.Point p = points.get(i);
            if (i > 0) body.append(',');
            body.append(String.format(Locale.ROOT, "[%d,%.5f,%.5f]", p.epochSeconds, p.lat, p.lon));
        }
        body.append("]}");
        return new Message(topic + TRACK, null, body.toString(), MIN, null, null);
    }

    static String mapLink(double lat, double lon) {
        return String.format(Locale.ROOT, "https://www.openstreetmap.org/?mlat=%.5f&mlon=%.5f#map=17/%.5f/%.5f",
                lat, lon, lat, lon);
    }
}
