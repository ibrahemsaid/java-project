package com.inventory.controller;

import com.inventory.dao.UserDao;
import com.inventory.model.UserSummary;
import com.inventory.service.UserService;
import com.inventory.util.PaginationComponent;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;

import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;

public class UserController implements DisposableController {
    private static final Logger LOGGER =
            Logger.getLogger(UserController.class.getName());

    private final UserService userService;
    private final AuthenticatedSession authenticatedSession;
    private final LatestTaskRunner<UserDao.UserPageResult> refreshTasks;

    @FXML
    private TextField searchField;

    @FXML
    private ComboBox<String> roleFilter;

    @FXML
    private TableView<UserSummary> userTable;

    @FXML
    private TableColumn<UserSummary, Number> idColumn;

    @FXML
    private TableColumn<UserSummary, String> usernameColumn;

    @FXML
    private TableColumn<UserSummary, String> roleColumn;

    @FXML
    private TableColumn<UserSummary, String> createdColumn;

    @FXML
    private Label selectedIdLabel;

    @FXML
    private Label selectedUsernameLabel;

    @FXML
    private Label selectedRoleLabel;

    @FXML
    private Label selectedCreatedLabel;

    @FXML
    private Label statusLabel;

    @FXML
    private PaginationComponent pagination;

    private boolean suppressPageChange;

    public UserController(
            UserService userService,
            AuthenticatedSession authenticatedSession) {
        this(
                userService,
                authenticatedSession,
                BackgroundTaskExecutor.shared());
    }

    UserController(
            UserService userService,
            AuthenticatedSession authenticatedSession,
            Executor taskExecutor) {
        this.userService = Objects.requireNonNull(userService);
        if (authenticatedSession == null
                || !authenticatedSession.isAdmin()
                || authenticatedSession.getUserId() <= 0
                || authenticatedSession.getUsername() == null
                || authenticatedSession.getUsername().isBlank()) {
            throw new SecurityException("Only a valid Admin session can access Users.");
        }
        this.authenticatedSession = authenticatedSession;
        this.refreshTasks = new LatestTaskRunner<>(taskExecutor);
    }

    @FXML
    private void initialize() {
        idColumn.setCellValueFactory(
                cell -> new ReadOnlyObjectWrapper<>(cell.getValue().id()));
        usernameColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().username()));
        roleColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(cell.getValue().role()));
        createdColumn.setCellValueFactory(
                cell -> new ReadOnlyStringWrapper(formatCreated(
                        cell.getValue().createdAt())));

        roleFilter.getItems().setAll("ALL", "ADMIN", "USER");
        roleFilter.getSelectionModel().select("ALL");
        roleFilter.setOnAction(event -> resetAndRefresh());
        searchField.textProperty().addListener(
                (observable, oldValue, newValue) -> resetAndRefresh());
        pagination.setPageChangeListener(page -> {
            if (!suppressPageChange) {
                requestRefresh();
            }
        });

        userTable.getSelectionModel().selectedItemProperty().addListener(
                (observable, previous, selected) -> showDetails(selected));
        requestRefresh();
    }

    private void resetAndRefresh() {
        suppressPageChange = true;
        pagination.reset();
        suppressPageChange = false;
        requestRefresh();
    }

    private void requestRefresh() {
        String query = searchField.getText();
        UserDao.RoleFilter role = roleFilter.getValue() == null
                ? UserDao.RoleFilter.ALL
                : UserDao.RoleFilter.valueOf(roleFilter.getValue());
        int page = pagination.getCurrentPage();
        int pageSize = pagination.getPageSize();

        statusLabel.setText("Loading users...");
        refreshTasks.submitSafely(
                () -> userService.getUsers(
                        authenticatedSession, query, role, page, pageSize),
                result -> {
                    pagination.setTotalItems(result.totalItems());
                    userTable.getItems().setAll(result.users());
                    statusLabel.setText(result.totalItems() == 1
                            ? "1 user"
                            : result.totalItems() + " users");
                    if (result.users().isEmpty()) {
                        showDetails(null);
                    }
                },
                failure -> {
                    LOGGER.log(Level.WARNING, "Unable to load users.", failure);
                    pagination.setTotalItems(0);
                    userTable.getItems().clear();
                    statusLabel.setText("Unable to load users.");
                    showDetails(null);
                });
    }

    private void showDetails(UserSummary user) {
        selectedIdLabel.setText(user == null ? "—" : Long.toString(user.id()));
        selectedUsernameLabel.setText(user == null ? "—" : user.username());
        selectedRoleLabel.setText(user == null ? "—" : user.role());
        selectedCreatedLabel.setText(
                user == null ? "—" : formatCreated(user.createdAt()));
    }

    private String formatCreated(java.time.LocalDateTime createdAt) {
        return createdAt == null ? "—" : createdAt.toString().replace('T', ' ');
    }

    @Override
    public void dispose() {
        refreshTasks.invalidate();
        userTable.getItems().clear();
        showDetails(null);
    }
}
