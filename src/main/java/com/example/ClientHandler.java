import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

public class ClientHandler extends Thread {

    private static final String[][] TIPI = {
        {"txt",  "text/plain; charset=utf-8"},
        {"md",   "text/markdown; charset=utf-8"},
        {"csv",  "text/csv; charset=utf-8"},
        {"html", "text/html; charset=utf-8"}
    };

    private static final DateTimeFormatter FORMATO_DATA = DateTimeFormatter.RFC_1123_DATE_TIME;

    private final Socket socket;
    private final File dirDocumenti;

    public ClientHandler(Socket socket, File dirDocumenti) {
        this.socket = socket;
        this.dirDocumenti = dirDocumenti;
    }

    @Override
    public void run() {
        try (Socket s = this.socket) {
            gestisci();
        } catch (IOException e) {
            System.err.println("Errore connessione: " + e.getMessage());
        }
    }

    private void gestisci() throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        OutputStream outStream = socket.getOutputStream();
        PrintWriter out = new PrintWriter(new OutputStreamWriter(outStream, StandardCharsets.UTF_8), false);

        String primaRiga = in.readLine();
        if (primaRiga == null) {
            return;
        }
        System.out.println(primaRiga);

        Map<String, String> headers = new HashMap<>();
        boolean fineHeader = false;
        boolean headerErrato = false;

        String riga;
        while ((riga = in.readLine()) != null) {
            System.out.println(riga);
            if (riga.isEmpty()) {
                fineHeader = true;
                break;
            }
            int pos = riga.indexOf(':');
            if (pos <= 0) {
                headerErrato = true;
            } else {
                headers.put(riga.substring(0, pos).trim().toLowerCase(), riga.substring(pos + 1).trim());
            }
        }

        if (!fineHeader) {
            return;
        }

        if (headers.containsKey("user-agent")) {
            System.out.println("User-Agent: " + headers.get("user-agent"));
        }

        if (headerErrato || primaRiga.trim().isEmpty()) {
            inviaErrore(out, outStream, 400, "Bad Request", "Richiesta non valida");
            return;
        }

        String[] parti = primaRiga.trim().split("\\s+");
        if (parti.length != 3) {
            inviaErrore(out, outStream, 400, "Bad Request", "Formato richiesta errato");
            return;
        }

        String comando = parti[0];
        String risorsa = parti[1];
        String versione = parti[2];

        if (!risorsa.startsWith("/") || !versione.startsWith("HTTP/")) {
            inviaErrore(out, outStream, 400, "Bad Request", "Risorsa o versione non valida");
            return;
        }
        if (!versione.equals("HTTP/1.0") && !versione.equals("HTTP/1.1")) {
            inviaErrore(out, outStream, 505, "Version Not Supported", "Versione HTTP non supportata");
            return;
        }
        if (!controllaPercorso(risorsa)) {
            inviaErrore(out, outStream, 400, "Bad Request", "Percorso non ammesso");
            return;
        }

        switch (comando) {
            case "GET":
                gestisciLettura(out, outStream, risorsa, headers, false);
                break;
            case "HEAD":
                gestisciLettura(out, outStream, risorsa, headers, true);
                break;
            case "PUT":
                gestisciScrittura(in, out, outStream, risorsa, headers);
                break;
            default:
                inviaErrore(out, outStream, 501, "Not Implemented", "Comando non supportato");
                break;
        }
    }

    private boolean controllaPercorso(String risorsa) {
        if (risorsa.equals("/")) {
            return true;
        }
        if (risorsa.endsWith("/") || risorsa.contains("\\")) {
            return false;
        }

        String[] segmenti = risorsa.split("/");
        for (int i = 1; i < segmenti.length; i++) {
            if (segmenti[i].isEmpty() || segmenti[i].contains(".")) {
                return false;
            }
        }
        return true;
    }

    private void gestisciLettura(PrintWriter out, OutputStream outStream,
                                 String risorsa, Map<String, String> headers,
                                 boolean soloHead) throws IOException {
        File target = risorsa.equals("/") ? dirDocumenti : new File(dirDocumenti, risorsa.substring(1));

        if (target.isDirectory()) {
            inviaIndiceCartella(out, outStream, target, risorsa, soloHead);
            return;
        }

        String accept = headers.get("accept");
        File fileScelto = null;
        String mimeScelto = null;
        boolean esisteAltroTipo = false;

        if (accept == null || accept.contains("*/*")) {
            for (String[] tipo : TIPI) {
                File f = new File(target.getParentFile(), target.getName() + "." + tipo[0]);
                if (f.isFile()) {
                    fileScelto = f;
                    mimeScelto = tipo[1];
                    break;
                }
            }
        } else {
            for (String pref : accept.split(",")) {
                String ext = trovaEstensione(pulisciTipo(pref));
                if (ext != null) {
                    File f = new File(target.getParentFile(), target.getName() + "." + ext);
                    if (f.isFile()) {
                        fileScelto = f;
                        mimeScelto = trovaMime(ext);
                        break;
                    }
                }
            }
            if (fileScelto == null) {
                for (String[] tipo : TIPI) {
                    if (new File(target.getParentFile(), target.getName() + "." + tipo[0]).isFile()) {
                        esisteAltroTipo = true;
                        break;
                    }
                }
            }
        }

        if (fileScelto == null) {
            if (esisteAltroTipo) {
                inviaErrore(out, outStream, 406, "Not Acceptable", "Formato non disponibile");
            } else {
                inviaErrore(out, outStream, 404, "Not Found", "Il file \"" + risorsa + "\" non esiste.");
            }
            return;
        }

        long modMillis = fileScelto.lastModified();
        String lastModified = FORMATO_DATA.format(Instant.ofEpochMilli(modMillis).atZone(ZoneOffset.UTC));

        if (headers.containsKey("if-modified-since")) {
            try {
                Instant dataClient = ZonedDateTime.parse(headers.get("if-modified-since"), FORMATO_DATA).toInstant();
                if (modMillis / 1000 <= dataClient.getEpochSecond()) {
                    inviaRisposta(out, outStream, 304, "Not Modified", null, lastModified, new byte[0], true);
                    return;
                }
            } catch (DateTimeParseException ignored) {
            }
        }

        try {
            byte[] dati = Files.readAllBytes(fileScelto.toPath());
            inviaRisposta(out, outStream, 200, "OK", mimeScelto, lastModified, dati, soloHead);
        } catch (IOException e) {
            inviaErrore(out, outStream, 500, "Internal Server Error", "Errore lettura file");
        }
    }

    private void inviaIndiceCartella(PrintWriter out, OutputStream outStream, File cartella,
                                     String risorsa, boolean soloHead) throws IOException {
        File index = new File(cartella, "index.html");
        if (index.isFile()) {
            byte[] dati = Files.readAllBytes(index.toPath());
            String lastMod = FORMATO_DATA.format(Instant.ofEpochMilli(index.lastModified()).atZone(ZoneOffset.UTC));
            inviaRisposta(out, outStream, 200, "OK", "text/html; charset=utf-8", lastMod, dati, soloHead);
            return;
        }

        File[] elementi = cartella.listFiles();
        if (elementi == null) {
            inviaErrore(out, outStream, 500, "Internal Server Error", "Errore lettura cartella");
            return;
        }
        Arrays.sort(elementi);

        String base = risorsa.equals("/") ? "" : risorsa;
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
            .append("<title>Archivio ").append(risorsa).append("</title></head><body>\n")
            .append("  <h1>Archivio ").append(risorsa).append("</h1>\n")
            .append("  <ul>\n");

        for (File f : elementi) {
            if (f.isDirectory()) {
                html.append("    <li><a href=\"").append(base).append("/").append(f.getName())
                    .append("\">").append(f.getName()).append("/</a></li>\n");
            }
        }

        for (File f : elementi) {
            if (f.isFile()) {
                String nome = f.getName();
                int punto = nome.lastIndexOf('.');
                if (punto > 0) {
                    String soloNome = nome.substring(0, punto);
                    String ext = nome.substring(punto + 1).toLowerCase();
                    if (trovaMime(ext) != null) {
                        html.append("    <li><a href=\"").append(base).append("/").append(soloNome)
                            .append("\">").append(soloNome).append("</a> (")
                            .append(ext).append(", ").append(f.length()).append(" byte)</li>\n");
                    }
                }
            }
        }

        html.append("  </ul>\n");
        if (!risorsa.equals("/")) {
            html.append("  <p><a href=\"/\">Torna all'inizio</a></p>\n");
        }
        html.append("</body></html>");

        byte[] dati = html.toString().getBytes(StandardCharsets.UTF_8);
        inviaRisposta(out, outStream, 200, "OK", "text/html; charset=utf-8", null, dati, soloHead);
    }

    private void gestisciScrittura(BufferedReader in, PrintWriter out, OutputStream outStream,
                                   String risorsa, Map<String, String> headers) throws IOException {
        if (risorsa.equals("/")) {
            inviaErrore(out, outStream, 400, "Bad Request", "Percorso non valido");
            return;
        }
        if (!headers.containsKey("content-length")) {
            inviaErrore(out, outStream, 411, "Length Required", "Content-Length mancante");
            return;
        }

        int lunghezza;
        try {
            lunghezza = Integer.parseInt(headers.get("content-length"));
            if (lunghezza < 0) {
                inviaErrore(out, outStream, 400, "Bad Request", "Content-Length negativo");
                return;
            }
        } catch (NumberFormatException e) {
            inviaErrore(out, outStream, 400, "Bad Request", "Content-Length non valido");
            return;
        }

        if (!headers.containsKey("content-type")) {
            inviaErrore(out, outStream, 400, "Bad Request", "Content-Type mancante");
            return;
        }

        String ext = trovaEstensione(pulisciTipo(headers.get("content-type")));
        if (ext == null) {
            inviaErrore(out, outStream, 415, "Unsupported Media Type", "Tipo file non supportato");
            return;
        }

        StringBuilder corpo = new StringBuilder();
        int byteLetti = 0;
        while (byteLetti < lunghezza) {
            int c = in.read();
            if (c == -1) {
                break;
            }
            corpo.append((char) c);
            byteLetti += String.valueOf((char) c).getBytes(StandardCharsets.UTF_8).length;
        }

        if (byteLetti < lunghezza) {
            inviaErrore(out, outStream, 400, "Bad Request", "Contenuto incompleto");
            return;
        }

        File fileBase = new File(dirDocumenti, risorsa.substring(1));
        File cartella = fileBase.getParentFile();
        if (cartella == null || !cartella.isDirectory()) {
            inviaErrore(out, outStream, 404, "Not Found", "Cartella inesistente");
            return;
        }

        File fileFinale = new File(cartella, fileBase.getName() + "." + ext);
        boolean esisteva = fileFinale.exists();

        try {
            Files.write(fileFinale.toPath(), corpo.toString().getBytes(StandardCharsets.UTF_8));
            if (esisteva) {
                inviaRisposta(out, outStream, 200, "OK", "text/plain; charset=utf-8", null,
                        "File aggiornato\n".getBytes(StandardCharsets.UTF_8), false);
            } else {
                inviaRisposta(out, outStream, 201, "Created", "text/plain; charset=utf-8", null,
                        "File creato\n".getBytes(StandardCharsets.UTF_8), false);
            }
        } catch (IOException e) {
            inviaErrore(out, outStream, 500, "Internal Server Error", "Errore salvataggio file");
        }
    }

    private void inviaRisposta(PrintWriter out, OutputStream outStream, int codice, String stato,
                               String contentType, String lastModified,
                               byte[] corpo, boolean soloHead) throws IOException {
        System.out.println("Risposta: " + codice + " " + stato);

        out.print("HTTP/1.0 " + codice + " " + stato + "\r\n");
        if (codice != 304) {
            if (contentType != null) {
                out.print("Content-Type: " + contentType + "\r\n");
            }
            out.print("Content-Length: " + corpo.length + "\r\n");
        }
        if (lastModified != null) {
            out.print("Last-Modified: " + lastModified + "\r\n");
        }
        out.print("Connection: close\r\n\r\n");
        out.flush();

        if (!soloHead && corpo.length > 0) {
            outStream.write(corpo);
            outStream.flush();
        }
    }

    private void inviaErrore(PrintWriter out, OutputStream outStream, int codice, String stato, String msg) throws IOException {
        inviaRisposta(out, outStream, codice, stato, "text/plain; charset=utf-8", null, (msg + "\n").getBytes(StandardCharsets.UTF_8), false);
    }

    private String pulisciTipo(String tipo) {
        int pos = tipo.indexOf(';');
        if (pos != -1) {
            tipo = tipo.substring(0, pos);
        }
        return tipo.trim().toLowerCase();
    }

    private String trovaEstensione(String mime) {
        for (String[] tipo : TIPI) {
            if (pulisciTipo(tipo[1]).equals(mime)) {
                return tipo[0];
            }
        }
        return null;
    }

    private String trovaMime(String estensione) {
        for (String[] tipo : TIPI) {
            if (tipo[0].equalsIgnoreCase(estensione)) {
                return tipo[1];
            }
        }
        return null;
    }
}
