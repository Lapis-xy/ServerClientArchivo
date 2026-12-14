import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

public class GestoreRichiesta extends Thread {

    private static final Map<String, String> FORMATI = Map.of(
        "txt",  "text/plain; charset=utf-8",
        "md",   "text/markdown; charset=utf-8",
        "csv",  "text/csv; charset=utf-8",
        "html", "text/html; charset=utf-8"
    );

    private static final DateTimeFormatter DATA_HTTP = DateTimeFormatter.RFC_1123_DATE_TIME;

    private final Socket client;
    private final File root;

    public GestoreRichiesta(Socket client, File root) {
        this.client = client;
        this.root = root;
    }

    @Override
    public void run() {
        try (Socket s = this.client) {
            elabora();
        } catch (IOException e) {
            System.err.println("Errore socket: " + e.getMessage());
        }
    }

    private void elabora() throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
        OutputStream rawOut = client.getOutputStream();
        PrintWriter out = new PrintWriter(new OutputStreamWriter(rawOut, StandardCharsets.UTF_8), false);

        String requestLine = in.readLine();
        if (requestLine == null || requestLine.isBlank()) return;
        System.out.println(requestLine);

        Map<String, String> header = new HashMap<>();
        boolean fineHeader = false;
        boolean malformato = false;

        String riga;
        while ((riga = in.readLine()) != null) {
            System.out.println(riga);
            if (riga.isEmpty()) {
                fineHeader = true;
                break;
            }
            int sep = riga.indexOf(':');
            if (sep <= 0) {
                malformato = true;
            } else {
                header.put(riga.substring(0, sep).trim().toLowerCase(), riga.substring(sep + 1).trim());
            }
        }

        if (!fineHeader) return;
        if (header.containsKey("user-agent")) {
            System.out.println("User-Agent: " + header.get("user-agent"));
        }

        String[] pezzi = requestLine.trim().split("\\s+");
        if (malformato || pezzi.length != 3) {
            mandaErrore(out, rawOut, 400, "Bad Request", "Richiesta non valida");
            return;
        }

        String metodo = pezzi[0];
        String path = pezzi[1];
        String proto = pezzi[2];

        if (!path.startsWith("/") || !proto.startsWith("HTTP/")) {
            mandaErrore(out, rawOut, 400, "Bad Request", "Percorso o protocollo errato");
            return;
        }
        if (!proto.equals("HTTP/1.0") && !proto.equals("HTTP/1.1")) {
            mandaErrore(out, rawOut, 505, "Version Not Supported", "Versione HTTP non supportata");
            return;
        }
        if (!pathValido(path)) {
            mandaErrore(out, rawOut, 400, "Bad Request", "Percorso non ammesso");
            return;
        }

        switch (metodo) {
            case "GET" -> leggi(out, rawOut, path, header, false);
            case "HEAD" -> leggi(out, rawOut, path, header, true);
            case "PUT" -> salva(in, out, rawOut, path, header);
            default -> mandaErrore(out, rawOut, 501, "Not Implemented", "Metodo non supportato");
        }
    }

    private boolean pathValido(String path) {
        if (path.equals("/")) return true;
        if (path.endsWith("/") || path.contains("\\")) return false;

        String[] parti = path.split("/");
        for (int i = 1; i < parti.length; i++) {
            if (parti[i].isEmpty() || parti[i].contains(".")) return false;
        }
        return true;
    }

    private void leggi(PrintWriter out, OutputStream rawOut, String path,
                       Map<String, String> header, boolean soloHeader) throws IOException {
        File target = path.equals("/") ? root : new File(root, path.substring(1));

        if (target.isDirectory()) {
            mostraCartella(out, rawOut, target, path, soloHeader);
            return;
        }

        String accept = header.get("accept");
        File scelto = null;
        String mime = null;
        boolean altroFormato = false;

        if (accept == null || accept.contains("*/*")) {
            for (var entry : FORMATI.entrySet()) {
                File f = new File(target.getParentFile(), target.getName() + "." + entry.getKey());
                if (f.isFile()) {
                    scelto = f;
                    mime = entry.getValue();
                    break;
                }
            }
        } else {
            for (String pref : accept.split(",")) {
                String ext = estensioneDaMime(pulisciMime(pref));
                if (ext != null) {
                    File f = new File(target.getParentFile(), target.getName() + "." + ext);
                    if (f.isFile()) {
                        scelto = f;
                        mime = FORMATI.get(ext);
                        break;
                    }
                }
            }
            if (scelto == null) {
                for (String ext : FORMATI.keySet()) {
                    if (new File(target.getParentFile(), target.getName() + "." + ext).isFile()) {
                        altroFormato = true;
                        break;
                    }
                }
            }
        }

        if (scelto == null) {
            if (altroFormato) {
                mandaErrore(out, rawOut, 406, "Not Acceptable", "Formato non disponibile");
            } else {
                mandaErrore(out, rawOut, 404, "Not Found", "Il file \"" + path + "\" non esiste.");
            }
            return;
        }

        long ultimaMod = scelto.lastModified();
        String dataMod = DATA_HTTP.format(Instant.ofEpochMilli(ultimaMod).atZone(ZoneOffset.UTC));

        if (header.containsKey("if-modified-since")) {
            try {
                Instant dataClient = ZonedDateTime.parse(header.get("if-modified-since"), DATA_HTTP).toInstant();
                if (ultimaMod / 1000 <= dataClient.getEpochSecond()) {
                    rispondi(out, rawOut, 304, "Not Modified", null, dataMod, new byte[0], true);
                    return;
                }
            } catch (DateTimeParseException ignored) {}
        }

        try {
            byte[] byteFile = Files.readAllBytes(scelto.toPath());
            rispondi(out, rawOut, 200, "OK", mime, dataMod, byteFile, soloHeader);
        } catch (IOException e) {
            mandaErrore(out, rawOut, 500, "Internal Server Error", "Impossibile leggere il file");
        }
    }

    private void mostraCartella(PrintWriter out, OutputStream rawOut, File dir,
                                String path, boolean soloHeader) throws IOException {
        File index = new File(dir, "index.html");
        if (index.isFile()) {
            String dataMod = DATA_HTTP.format(Instant.ofEpochMilli(index.lastModified()).atZone(ZoneOffset.UTC));
            rispondi(out, rawOut, 200, "OK", "text/html; charset=utf-8", dataMod, Files.readAllBytes(index.toPath()), soloHeader);
            return;
        }

        File[] lista = dir.listFiles();
        if (lista == null) {
            mandaErrore(out, rawOut, 500, "Internal Server Error", "Errore lettura cartella");
            return;
        }
        Arrays.sort(lista);

        String base = path.equals("/") ? "" : path;
        StringBuilder html = new StringBuilder()
            .append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
            .append("<title>Archivio ").append(path).append("</title></head><body>\n")
            .append("  <h1>Archivio ").append(path).append("</h1>\n  <ul>\n");

        for (File f : lista) {
            if (f.isDirectory()) {
                html.append("    <li><a href=\"").append(base).append("/").append(f.getName())
                    .append("\">").append(f.getName()).append("/</a></li>\n");
            }
        }

        for (File f : lista) {
            if (f.isFile()) {
                String nome = f.getName();
                int dot = nome.lastIndexOf('.');
                if (dot > 0) {
                    String senzaEst = nome.substring(0, dot);
                    String ext = nome.substring(dot + 1).toLowerCase();
                    if (FORMATI.containsKey(ext)) {
                        html.append("    <li><a href=\"").append(base).append("/").append(senzaEst)
                            .append("\">").append(senzaEst).append("</a> (")
                            .append(ext).append(", ").append(f.length()).append(" byte)</li>\n");
                    }
                }
            }
        }

        html.append("  </ul>\n");
        if (!path.equals("/")) {
            html.append("  <p><a href=\"/\">Torna all'inizio</a></p>\n");
        }
        html.append("</body></html>");

        rispondi(out, rawOut, 200, "OK", "text/html; charset=utf-8", null, html.toString().getBytes(StandardCharsets.UTF_8), soloHeader);
    }

    private void salva(BufferedReader in, PrintWriter out, OutputStream rawOut,
                       String path, Map<String, String> header) throws IOException {
        if (path.equals("/")) {
            mandaErrore(out, rawOut, 400, "Bad Request", "Percorso non valido");
            return;
        }
        if (!header.containsKey("content-length")) {
            mandaErrore(out, rawOut, 411, "Length Required", "Content-Length mancante");
            return;
        }

        int len;
        try {
            len = Integer.parseInt(header.get("content-length"));
            if (len < 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            mandaErrore(out, rawOut, 400, "Bad Request", "Content-Length non valido");
            return;
        }

        if (!header.containsKey("content-type")) {
            mandaErrore(out, rawOut, 400, "Bad Request", "Content-Type mancante");
            return;
        }

        String ext = estensioneDaMime(pulisciMime(header.get("content-type")));
        if (ext == null) {
            mandaErrore(out, rawOut, 415, "Unsupported Media Type", "Formato non supportato");
            return;
        }

        StringBuilder body = new StringBuilder();
        int letti = 0;
        while (letti < len) {
            int c = in.read();
            if (c == -1) break;
            body.append((char) c);
            letti += String.valueOf((char) c).getBytes(StandardCharsets.UTF_8).length;
        }

        if (letti < len) {
            mandaErrore(out, rawOut, 400, "Bad Request", "Contenuto incompleto");
            return;
        }

        File dest = new File(root, path.substring(1));
        File dir = dest.getParentFile();
        if (dir == null || !dir.isDirectory()) {
            mandaErrore(out, rawOut, 404, "Not Found", "Cartella inesistente");
            return;
        }

        File fileFinale = new File(dir, dest.getName() + "." + ext);
        boolean esiste = fileFinale.exists();

        try {
            Files.writeString(fileFinale.toPath(), body.toString(), StandardCharsets.UTF_8);
            int status = esiste ? 200 : 201;
            String testoStatus = esiste ? "OK" : "Created";
            String msg = esiste ? "File aggiornato\n" : "File creato\n";
            rispondi(out, rawOut, status, testoStatus, "text/plain; charset=utf-8", null, msg.getBytes(StandardCharsets.UTF_8), false);
        } catch (IOException e) {
            mandaErrore(out, rawOut, 500, "Internal Server Error", "Errore durante il salvataggio");
        }
    }

    private void rispondi(PrintWriter out, OutputStream rawOut, int codice, String stato,
                          String mime, String lastMod, byte[] body, boolean soloHeader) throws IOException {
        System.out.println("Risposta: " + codice + " " + stato);

        out.print("HTTP/1.0 " + codice + " " + stato + "\r\n");
        if (codice != 304) {
            if (mime != null) out.print("Content-Type: " + mime + "\r\n");
            out.print("Content-Length: " + body.length + "\r\n");
        }
        if (lastMod != null) out.print("Last-Modified: " + lastMod + "\r\n");
        out.print("Connection: close\r\n\r\n");
        out.flush();

        if (!soloHeader && body.length > 0) {
            rawOut.write(body);
            rawOut.flush();
        }
    }

    private void mandaErrore(PrintWriter out, OutputStream rawOut, int codice, String stato, String msg) throws IOException {
        rispondi(out, rawOut, codice, stato, "text/plain; charset=utf-8", null, (msg + "\n").getBytes(StandardCharsets.UTF_8), false);
    }

    private String pulisciMime(String mime) {
        int sep = mime.indexOf(';');
        return (sep != -1 ? mime.substring(0, sep) : mime).trim().toLowerCase();
    }

    private String estensioneDaMime(String mime) {
        for (var entry : FORMATI.entrySet()) {
            if (pulisciMime(entry.getValue()).equals(mime)) return entry.getKey();
        }
        return null;
    }
}
