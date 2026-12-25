package ru.nstu.labs.client.remote;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.stage.Stage;
import ru.nstu.labs.client.WarehouseWindow;

public class RemoteWarehouseApp extends Application {
  private HttpWarehouseClient api;
  private WarehouseWindow window;

  public static void main(String[] args) {
    launch(args);
  }

  @Override
  public void start(Stage stage) {
    String address = getParameters().getNamed().getOrDefault("server", "http://127.0.0.1:8080");
    try {
      api = new HttpWarehouseClient(address);
    } catch (IllegalArgumentException error) {
      new Alert(Alert.AlertType.ERROR, error.getMessage()).showAndWait();
      Platform.exit();
      return;
    }
    window = new WarehouseWindow(api, "ЛР6 · REST-клиент · " + address);
    window.show(stage);
  }

  @Override
  public void stop() {
    if (window != null) window.close();
    if (api != null) api.close();
  }
}
