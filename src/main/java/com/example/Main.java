import java.io.*;
import java.net.*;

public class ServerArchivio {

    

    public static void main(String[] args) {
        File dirDocumenti = new File("documenti");
        if (!dirDocumenti.exists()) {
            dirDocumenti.mkdir();
        }

        System.out.println("Server avviato sulla porta " + 3000);

        try (ServerSocket serverSocket = new ServerSocket(3000)) {
            while (true) {
                try {
                    Socket socket = serverSocket.accept();
                    ClientHandler gestore = new GestoreClient(socket, dirDocumenti);
                    gestore.start();
                } catch (IOException e) {
                    System.err.println("Errore connessione: " + e.getMessage());
                }
            }
        } catch (IOException e) {
            System.err.println("Errore avvio server: " + e.getMessage());
        }
    }
}
