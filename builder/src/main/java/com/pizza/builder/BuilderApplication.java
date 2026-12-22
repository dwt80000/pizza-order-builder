package com.pizza.builder;

import com.pizza.core.Menu;
import com.pizza.core.OrderException;
import java.time.Duration;
import java.util.Scanner;

/** The order builder. Optional argument: the service URL. */
public class BuilderApplication {
    public static void main(String[] args) {
        ServiceClient client;
        try {
            client = new ServiceClient(args.length > 0 ? args[0] : "http://127.0.0.1:8080", Duration.ofSeconds(3));
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.exit(1);
            return;
        }
        Menu menu;
        try {
            menu = client.menu();
        } catch (NoAnswerException | RefusedException e) {
            System.out.println("The order service is not answering. You can build an order with the built-in menu; "
                    + "prices are confirmed when you send it.");
            menu = Menu.load();
        }
        var console = new Console(new Session(client, menu));
        System.out.println(Console.menu(menu) + "\n\n" + Console.HELP);

        var in = new Scanner(System.in);
        System.out.print("\npizza> ");
        while (in.hasNextLine()) {
            String line = in.nextLine().strip();
            if (line.equalsIgnoreCase("quit")) {
                return;
            }
            if (!line.isEmpty()) {
                System.out.println(answer(console, line));
            }
            System.out.print("\npizza> ");
        }
    }

    private static String answer(Console console, String line) {
        try {
            return console.run(line);
        } catch (OrderException | RefusedException e) {
            return "! " + e.getMessage();
        } catch (NoAnswerException e) {
            return "! No answer from the order service. Your request may or may not have gone through; "
                    + "repeat the same command to retry. It will not be applied twice.";
        }
    }
}
