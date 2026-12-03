document.addEventListener("DOMContentLoaded", () => {
    const feedback = document.getElementById("kitchen-feedback");
    const refreshButton = document.getElementById("refresh-kitchen");
    const refresh = (showProgress = false) => loadKitchenOrders(feedback, refreshButton, showProgress);

    refreshButton?.addEventListener("click", () => refresh(true));
    refresh();
    window.setInterval(() => refresh(), 10000);
});

let kitchenRefreshInProgress = false;

async function loadKitchenOrders(feedback, refreshButton, showProgress) {
    const readyContainer = document.getElementById("kitchen-ready-orders");
    const openContainer = document.getElementById("kitchen-open-orders");
    if (!readyContainer || !openContainer || !feedback || kitchenRefreshInProgress) return;

    kitchenRefreshInProgress = true;
    const buttonText = refreshButton?.textContent;
    if (showProgress && refreshButton) {
        refreshButton.disabled = true;
        refreshButton.textContent = "Refreshing...";
        window.showMessage(feedback, "Refreshing orders...");
    }

    try {
        const orders = await window.restaurantApi("/api/orders");
        readyContainer.replaceChildren();
        openContainer.replaceChildren();

        const readyOrders = orders.filter((order) => order.status === "ready");
        const openOrders = orders.filter((order) => ["open", "preparing"].includes(order.status));
        renderOrderGroup(readyContainer, readyOrders, "No orders are ready to send.");
        openOrders.forEach((order) => openContainer.append(createOrderCard(order, feedback)));
        if (openOrders.length === 0) {
            renderEmptyMessage(openContainer, "There are no orders in preparation.");
        }
        if (showProgress) {
            window.showMessage(feedback, `Orders refreshed at ${new Date().toLocaleTimeString()}.`);
        }
    } catch (error) {
        window.showMessage(feedback, error.message, true);
    } finally {
        kitchenRefreshInProgress = false;
        if (showProgress && refreshButton) {
            refreshButton.disabled = false;
            refreshButton.textContent = buttonText;
        }
    }
}

function renderOrderGroup(container, orders, emptyMessage) {
    if (orders.length === 0) {
        renderEmptyMessage(container, emptyMessage);
        return;
    }
    orders.forEach((order) => container.append(createOrderCard(order)));
}

function renderEmptyMessage(container, message) {
    const empty = document.createElement("p");
    empty.className = "kitchen-empty";
    empty.textContent = message;
    container.append(empty);
}

function createOrderCard(order, feedback) {
    const card = document.createElement("article");
    card.className = "kitchen-order-card";
    const heading = document.createElement("h3");
    heading.textContent = `Order #${order.orderId}`;
    const table = document.createElement("p");
    table.textContent = `Table ${order.tableNumber}`;
    const waiter = document.createElement("p");
    waiter.textContent = `Waiter: ${order.waiterName}`;
    const status = document.createElement("p");
    status.className = "status-badge";
    status.textContent = order.status;
    const itemList = document.createElement("ul");
    order.items.forEach((item) => {
        const itemRow = document.createElement("li");
        itemRow.textContent = `${item.quantity} × ${item.itemName}`;
        itemList.append(itemRow);
    });
    card.append(heading, table, waiter, status, itemList);

    if (order.status === "open" || order.status === "preparing") {
        const readyButton = document.createElement("button");
        readyButton.type = "button";
        readyButton.className = "navi-button";
        readyButton.textContent = "Mark ready";
        readyButton.addEventListener("click", async () => {
            readyButton.disabled = true;
            try {
                await window.restaurantApi(`/api/orders/${order.orderId}/ready`, { method: "POST" });
                window.showMessage(feedback, `Order #${order.orderId} is ready for ${order.waiterName}.`);
                await loadKitchenOrders(feedback, null, false);
            } catch (error) {
                window.showMessage(feedback, error.message, true);
                readyButton.disabled = false;
            }
        });
        card.append(readyButton);
    }
    return card;
}
