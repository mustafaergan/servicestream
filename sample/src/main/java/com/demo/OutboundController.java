package com.demo;

import jakarta.xml.ws.BindingProvider;
import jakarta.xml.ws.Dispatch;
import jakarta.xml.ws.Service;
import jakarta.xml.ws.soap.SOAPBinding;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import javax.xml.namespace.QName;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/**
 * Outgoing calls: each endpoint calls the /orders service of this same application with a different HTTP client.
 * The exception is /call/soap, which calls a public SOAP test service on the internet.
 */
@RestController
public class OutboundController {
    private static final String JSON = "{\"customer\":\"Mehmet Demir\",\"total\":75.5}";

    private final String base;

    public OutboundController(@Value("${server.port:8080}") int port) {
        this.base = "http://localhost:" + port;
    }

    @GetMapping("/call/{client}")
    public String call(@PathVariable String client) throws Exception {
        switch (client) {
            case "urlconnection": return urlConnection(base + "/orders");
            case "jdk": return jdk();
            case "restclient": return restClient();
            case "restclient-simple": return simple();
            case "apache": return apache();
            case "okhttp": return okHttp();
            case "notfound": return urlConnection(base + "/missing");
            case "soap": return soap();
            case "refused": return urlConnection("http://localhost:1/nothing");
            default: return "unknown client";
        }
    }

    private String urlConnection(String url) throws Exception {
        boolean post = url.endsWith("/orders");
        HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
        try {
            c.setRequestMethod(post ? "POST" : "GET");
            c.setRequestProperty("Authorization", "Bearer demo-token");
            if (post) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(JSON.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            try (InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream()) {
                return code + " " + new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (java.net.ConnectException e) {
            return "refused";
        } finally {
            c.disconnect();
        }
    }

    private String jdk() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/orders"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON))
                .build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        return response.statusCode() + " " + response.body();
    }

    private String restClient() {
        return RestClient.create().post().uri(base + "/orders")
                .header("Content-Type", "application/json").body(JSON).retrieve().body(String.class);
    }

    private String simple() {
        return RestClient.builder().requestFactory(new SimpleClientHttpRequestFactory()).build()
                .get().uri(base + "/orders/7").retrieve().body(String.class);
    }

    private String apache() throws Exception {
        try (CloseableHttpClient client = HttpClients.createDefault()) {
            HttpPost post = new HttpPost(base + "/orders");
            post.setEntity(new StringEntity(JSON, ContentType.APPLICATION_JSON));
            return client.execute(post, response -> response.getCode() + " " + EntityUtils.toString(response.getEntity()));
        }
    }

    private String okHttp() throws Exception {
        Request request = new Request.Builder().url(base + "/orders")
                .post(okhttp3.RequestBody.create(JSON, MediaType.get("application/json"))).build();
        try (Response response = new OkHttpClient().newCall(request).execute()) {
            return response.code() + " " + response.body().string();
        }
    }

    /** A real JAX-WS client calling the public calculator test service: 5 + 3. */
    private String soap() throws Exception {
        String namespace = "http://tempuri.org/";
        QName port = new QName(namespace, "CalculatorSoap");
        Service service = Service.create(new QName(namespace, "Calculator"));
        service.addPort(port, SOAPBinding.SOAP11HTTP_BINDING, "http://www.dneonline.com/calculator.asmx");
        Dispatch<Source> dispatch = service.createDispatch(port, Source.class, Service.Mode.PAYLOAD);
        dispatch.getRequestContext().put(BindingProvider.SOAPACTION_USE_PROPERTY, Boolean.TRUE);
        dispatch.getRequestContext().put(BindingProvider.SOAPACTION_URI_PROPERTY, namespace + "Add");
        Source result = dispatch.invoke(new StreamSource(new StringReader(
                "<Add xmlns=\"" + namespace + "\"><intA>5</intA><intB>3</intB></Add>")));
        StringWriter text = new StringWriter();
        TransformerFactory.newInstance().newTransformer().transform(result, new StreamResult(text));
        return text.toString();
    }
}
