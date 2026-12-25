/*
 * Enhanced Music Controller
 * Radio stations extension: plays an internet radio URL on the receiver via UPnP/DLNA AVTransport.
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of the GNU
 * General Public License as published by the Free Software Foundation, either version 3 of the License,
 * or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without
 * even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details. You should have received a copy of the GNU General
 * Public License along with this program.
 */

package com.mkulesh.onpc.iscp;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sends a stream URL to a UPnP MediaRenderer. The renderer pulls the stream itself,
 * the phone is only used to send the command.
 * No Android dependencies: can be tested on a plain JVM.
 */
public final class UpnpRenderer
{
    private static final String AVT_ST = "urn:schemas-upnp-org:service:AVTransport:1";
    private static final int SSDP_PORT = 1900;
    private static final int SSDP_TIMEOUT_MS = 2500;
    private static final int HTTP_TIMEOUT_MS = 5000;

    // host -> AVTransport control URL
    private static final Map<String, String> controlUrls = new HashMap<>();

    private UpnpRenderer()
    {
        // utility class
    }

    /**
     * Blocking call: must not be used from the UI thread.
     */
    public static synchronized void play(final String host, final String streamUrl, final String title) throws IOException
    {
        String control = controlUrls.get(host);
        if (control == null)
        {
            control = discoverControlUrl(host);
            controlUrls.put(host, control);
        }
        try
        {
            playInternal(control, streamUrl, title);
        }
        catch (IOException e)
        {
            // cached control URL may be stale: rediscover once
            controlUrls.remove(host);
            control = discoverControlUrl(host);
            controlUrls.put(host, control);
            playInternal(control, streamUrl, title);
        }
    }

    /**
     * Blocking call: returns {transport state, current URI} of the renderer.
     */
    public static synchronized String[] query(final String host) throws IOException
    {
        String control = controlUrls.get(host);
        if (control == null)
        {
            control = discoverControlUrl(host);
            controlUrls.put(host, control);
        }
        final String info = soap(control, "GetTransportInfo", "<InstanceID>0</InstanceID>");
        final String media = soap(control, "GetMediaInfo", "<InstanceID>0</InstanceID>");
        return new String[]{ tag(info, "CurrentTransportState"), xmlUnescape(tag(media, "CurrentURI")) };
    }

    private static String tag(final String xml, final String name)
    {
        final Matcher m = Pattern.compile("<" + name + ">(.*?)</" + name + ">", Pattern.DOTALL).matcher(xml);
        return m.find() ? m.group(1).trim() : "";
    }

    static String xmlUnescape(final String s)
    {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    private static void playInternal(final String controlUrl, final String streamUrl, final String title) throws IOException
    {
        try
        {
            soap(controlUrl, "Stop", "<InstanceID>0</InstanceID>");
        }
        catch (IOException e)
        {
            // Stop fails if nothing is playing: ignore
        }
        final String didl = buildDidl(streamUrl, title);
        soap(controlUrl, "SetAVTransportURI",
                "<InstanceID>0</InstanceID><CurrentURI>" + xmlEscape(streamUrl) + "</CurrentURI>"
                        + "<CurrentURIMetaData>" + xmlEscape(didl) + "</CurrentURIMetaData>");
        soap(controlUrl, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>");
    }

    static String buildDidl(final String streamUrl, final String title)
    {
        final String lower = streamUrl.toLowerCase();
        final String mime = lower.contains("aac") ? "audio/aac" : "audio/mpeg";
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"0\" parentID=\"-1\" restricted=\"1\">"
                + "<dc:title>" + xmlEscape(title) + "</dc:title>"
                + "<upnp:class>object.item.audioItem.audioBroadcast</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + mime + ":*\">" + xmlEscape(streamUrl) + "</res>"
                + "</item></DIDL-Lite>";
    }

    static String xmlEscape(final String s)
    {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String soap(final String controlUrl, final String action, final String args) throws IOException
    {
        final String body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                + "<s:Body><u:" + action + " xmlns:u=\"" + AVT_ST + "\">" + args + "</u:" + action + ">"
                + "</s:Body></s:Envelope>";
        final byte[] data = body.getBytes(StandardCharsets.UTF_8);
        final HttpURLConnection c = (HttpURLConnection) new URL(controlUrl).openConnection();
        try
        {
            c.setConnectTimeout(HTTP_TIMEOUT_MS);
            c.setReadTimeout(HTTP_TIMEOUT_MS);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
            c.setRequestProperty("SOAPACTION", "\"" + AVT_ST + "#" + action + "\"");
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream os = c.getOutputStream())
            {
                os.write(data);
            }
            final int code = c.getResponseCode();
            if (code < 200 || code >= 300)
            {
                throw new IOException(action + ": HTTP " + code);
            }
            return new String(readAll(c.getInputStream()), StandardCharsets.UTF_8);
        }
        finally
        {
            c.disconnect();
        }
    }

    private static String discoverControlUrl(final String host) throws IOException
    {
        final String location = ssdpLocation(host);
        final String xml = httpGet(location);
        final Matcher services = Pattern.compile("<service>(.*?)</service>", Pattern.DOTALL).matcher(xml);
        while (services.find())
        {
            final String s = services.group(1);
            if (s.contains("urn:schemas-upnp-org:service:AVTransport:"))
            {
                final Matcher m = Pattern.compile("<controlURL>(.*?)</controlURL>", Pattern.DOTALL).matcher(s);
                if (m.find())
                {
                    final String ctrl = m.group(1).trim();
                    final Matcher base = Pattern.compile("<URLBase>(.*?)</URLBase>").matcher(xml);
                    final URL ref = new URL(base.find() ? base.group(1).trim() : location);
                    return new URL(ref, ctrl).toString();
                }
            }
        }
        throw new IOException("AVTransport service not found on " + host);
    }

    private static String ssdpLocation(final String host) throws IOException
    {
        final String req = "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:" + SSDP_PORT + "\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 1\r\n"
                + "ST: " + AVT_ST + "\r\n\r\n";
        final byte[] out = req.getBytes(StandardCharsets.US_ASCII);
        final InetAddress target = InetAddress.getByName(host);
        try (DatagramSocket socket = new DatagramSocket())
        {
            socket.setSoTimeout(SSDP_TIMEOUT_MS);
            // unicast to the receiver first, then multicast as a fallback
            socket.send(new DatagramPacket(out, out.length, target, SSDP_PORT));
            socket.send(new DatagramPacket(out, out.length, InetAddress.getByName("239.255.255.250"), SSDP_PORT));
            final long end = System.currentTimeMillis() + SSDP_TIMEOUT_MS;
            final byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < end)
            {
                final DatagramPacket p = new DatagramPacket(buf, buf.length);
                try
                {
                    socket.receive(p);
                }
                catch (SocketTimeoutException e)
                {
                    break;
                }
                if (!p.getAddress().equals(target))
                {
                    continue;
                }
                final String resp = new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII);
                final Matcher m = Pattern.compile("^LOCATION:\\s*(\\S+)", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE).matcher(resp);
                if (m.find())
                {
                    return m.group(1);
                }
            }
        }
        throw new IOException("No UPnP renderer answered at " + host);
    }

    private static String httpGet(final String url) throws IOException
    {
        final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try
        {
            c.setConnectTimeout(HTTP_TIMEOUT_MS);
            c.setReadTimeout(HTTP_TIMEOUT_MS);
            return new String(readAll(c.getInputStream()), StandardCharsets.UTF_8);
        }
        finally
        {
            c.disconnect();
        }
    }

    private static byte[] readAll(final InputStream is) throws IOException
    {
        try (InputStream in = is)
        {
            final ByteArrayOutputStream bo = new ByteArrayOutputStream();
            final byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0)
            {
                bo.write(b, 0, n);
            }
            return bo.toByteArray();
        }
    }
}
