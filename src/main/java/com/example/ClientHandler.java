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

    @Override
    public void run() {
        try{
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            String s = in.readLine();
            if(s.split(" ")[0].equals("LEGGI")){
                String nFile = s.split(" ")[1];
                formaTipo(nFile);
                
            }
            if (presente) {
                return;
            }
        }catch(Exception e){
            System.out.println(e);
        }
    }


private void leggiFile(){
    try{
        
        BufferedReader lettoreFile = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
      

        String riga;
        while ((riga = lettoreFile.readLine()) != null) {
            out.println(riga);
        }
    } catch (IOException e) {
        // Gestite l'errore distinguendo se lo stato è già stato inviato.
    }
}



private void formaTipo(String nfile){
    String filetxt = nfile + ".txt";
    File f = new File(cartella , filetxt);
    if(f.isFile()){
          out.println("OK FILE");
        out.println("TYPE TXT");
      
        
    }else if(f.isFile()){
        filetxt = nfile + ".md";
          out.println("OK FILE");
        out.println("TYPE MD");
  
    } else if(f.isFile()){
        filetxt = nfile + ".csv";
          out.println("OK FILE");
        out.println("TYPE MD");
       
    }else{
        out.println("ERR");
        return;
    }
        this.file =  f;
        leggiFile();
    return;
}
  

}