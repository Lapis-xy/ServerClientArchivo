package com.example;

import java.net.*;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

public class ClientHandler implements Runnable {

    private BufferedReader in;
    private PrintWriter out;
    private Socket socket;
    private File cartella = new File("documenti");
    private File file;
    private Boolean presente;
    public ClientHandler(Socket c) {
        this.socket = c;
    }
    String tipoFile;
    String Versione = "ARCH/1.0";
    String[][] TIPI = {
        {"txt", "text/plain; charset=utf-8"},
        {"md",  "text/markdown; charset=utf-8"},
        {"csv", "text/csv; charset=utf-8"},
    };

    @Override
    public void run() {
        try{
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String s = in.readLine();
            String parti[] = s.split(" ");
            if(parti[0].equals("LEGGI") && parti.length == 3 ){
                String Nome = (String) parti[1];
                System.out.println(parti[2]);
                System.out.println(Versione);
                if(parti[2].equals(Versione)){
                    if(Nome.contains("/")){
                        String nFile = Nome.split("/")[1];
                        formaTipo(nFile);
                    }else{
                        out.println(Versione + " 400 BADR EQUEST");
                    }
                }else{
                    out.println(Versione + " 505 Version Not Supported");
                }
               
                
            }else{
                out.println(Versione + " 501 Not Implemented");
            }
            
        }catch(Exception e){
            System.out.println(e);
        }
    }


private void leggiFile(){
    try{
        byte[] dati = Files.readAllBytes(file.toPath());
        String contenuto = new String(dati, StandardCharsets.UTF_8);
        
        out.println(Versione + " 200 OK");
        stampatipi();
        
        out.println("Content-length: " + dati.length);
        out.println(contenuto);
        
    } catch (IOException e) {
        // Gestite l'errore distinguendo se lo stato è già stato inviato.
    }
}



private void formaTipo(String nfile) {
    File fTxt = new File(cartella, nfile + ".txt");
    File fMd  = new File(cartella, nfile + ".md");
    File fCsv = new File(cartella, nfile + ".csv");

    if (fTxt.isFile()) {
        tipoFile = "txt";
        this.file = fTxt;
    } else if (fMd.isFile()) {
        tipoFile = "md";
        this.file = fMd;
    } else if (fCsv.isFile()) {
        tipoFile = "csv";
        this.file = fCsv;
    } else {
        out.println(Versione + " 404 Not Found");
        return;
    }
    leggiFile();
}
  
    public void stampatipi(){
        for(int i = 0; i <= 2; i++){
            if(TIPI[i][0].equals(tipoFile)){
                out.println("Content-Text: "+TIPI[i][1]);
                return;
            }
        }
      
    }

}