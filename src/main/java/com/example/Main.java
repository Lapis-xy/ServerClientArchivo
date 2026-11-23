package com.example;


import java.net.*;

public class Main {
    public static void main(String[] args) {
        
        try (ServerSocket ss = new ServerSocket(3000)){
                while (true) {   
                    System.out.println("Client Connesso");
                    Socket s = ss.accept();
                    ClientHandler c = new ClientHandler(s);
                    Thread t = new Thread(c);
                    t.start();
                }
        } catch (Exception e) {
       
            System.out.println(e);
        }

    }
}