package ru.nstu.labs.desktop;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.PayloadApplicationEvent;
import ru.nstu.labs.client.WarehouseWindow;
import ru.nstu.labs.server.WarehouseServer;
import ru.nstu.labs.server.WarehouseService;

public class EmbeddedWarehouseApp extends Application {
  private ConfigurableApplicationContext spring;
  private WarehouseWindow window;

  public static void main(String[] args) {
    launch(args);
  }

  @Override
  public void init() {
    spring =
        new SpringApplicationBuilder(WarehouseServer.class)
            .run(getParameters().getRaw().toArray(String[]::new));
  }

  @Override
  public void start(Stage stage) {
    window =
        new WarehouseWindow(spring.getBean(WarehouseService.class), "ЛР5 · JavaFX + Spring Boot");
    spring.addApplicationListener(
        event -> {
          if (event instanceof PayloadApplicationEvent<?> payload
              && payload.getPayload() instanceof WarehouseService.Changed change) {
            Platform.runLater(() -> window.warehouseChanged(change.revision()));
          }
        });
    window.show(stage);
  }

  @Override
  public void stop() {
    if (window != null) window.close();
    if (spring != null) spring.close();
  }
}
