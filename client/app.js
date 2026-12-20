
let socket = null;
let myColor = null;
let currentPlayer = null;
let gameStatus = "waiting";

const boardElement = document.getElementById("board");
const columnButtons = document.getElementById("columnButtons");
const messageElement = document.getElementById("message");

function showMessage(message) {
    messageElement.textContent = message;
}

function renderBoard(board) {
    boardElement.innerHTML = "";

    board.forEach(row => {
        row.forEach(cell => {
            const element = document.createElement("div");
            element.className = "cell";

            if (cell === "red") {
                element.classList.add("red");
            } else if (cell === "yellow") {
                element.classList.add("yellow");
            }

            boardElement.appendChild(element);
        });
    });

    renderColumnButtons();
}

function renderColumnButtons() {
    columnButtons.innerHTML = "";

    for (let column = 1; column <= 7; column++) {
        const button = document.createElement("button");
        button.textContent = "↓";
        button.disabled =
            !socket ||
            socket.readyState !== WebSocket.OPEN ||
            gameStatus !== "playing" ||
            currentPlayer !== myColor;

        button.addEventListener("click", () => {
            if (socket && socket.readyState === WebSocket.OPEN) {
                socket.send("MOVE " + column);
            }
        });

        columnButtons.appendChild(button);
    }
}

function updateGameStatus() {
    const statusElement = document.getElementById("gameStatus");

    if (gameStatus === "waiting") {
        statusElement.textContent = "Ожидание второго игрока";
    } else if (gameStatus === "playing") {
        statusElement.textContent =
            currentPlayer === myColor
                ? "Ваш ход!"
                : "Ход соперника";
    } else if (gameStatus === "won") {
        statusElement.textContent = "Игра завершена";
    } else if (gameStatus === "draw") {
        statusElement.textContent = "Ничья!";
    }

    renderColumnButtons();
}

function handleState(message) {
    const boardMatch = message.match(/:board (\[\[.*?\]\])/);

    if (!boardMatch) return;

    const rowMatches = [
        ...boardMatch[1].matchAll(
            /\[(?:nil|:red|:yellow)(?:\s+(?:nil|:red|:yellow))*\]/g
        )
    ];

    const board = rowMatches.map(match =>
        match[0].slice(1, -1).trim().split(/\s+/).map(cell => {
            if (cell === ":red") return "red";
            if (cell === ":yellow") return "yellow";
            return null;
        })
    );

    if (board.length === 6) {
        renderBoard(board);
    }

    const playerMatch = message.match(/:current-player :(red|yellow)/);
    if (playerMatch) {
        currentPlayer = playerMatch[1];
    }

    const statusMatch = message.match(/:status :(waiting|playing|won|draw)/);
    if (statusMatch) {
        gameStatus = statusMatch[1];
    }

    updateGameStatus();
}

function connect() {
    const name = document.getElementById("playerName").value.trim();

    if (!name) {
        showMessage("Введите имя игрока");
        return;
    }

    socket = new WebSocket("ws://localhost:8080");

    socket.onopen = () => {
        document.getElementById("connectionStatus").textContent =
            "Подключено к серверу";

        document.getElementById("connectButton").disabled = true;
        document.getElementById("disconnectButton").disabled = false;

        socket.send("JOIN " + name);
    };

    socket.onmessage = event => {
        const message = event.data;

        if (message.startsWith("WELCOME ")) {
            myColor = message.split(" ")[1].toLowerCase();

            document.getElementById("myColor").textContent =
                myColor === "red" ? "Красный" : "Жёлтый";

            renderColumnButtons();
            return;
        }

        if (message.startsWith("STATE ")) {
            handleState(message);
            return;
        }

        if (message.startsWith("WIN ")) {
            gameStatus = "won";
            const winner = message.split(" ")[1];
            showMessage(winner === myColor.toUpperCase()
                ? "Вы победили!"
                : "Победил соперник!");
            updateGameStatus();
            return;
        }

        if (message === "DRAW") {
            gameStatus = "draw";
            showMessage("Ничья!");
            updateGameStatus();
            return;
        }

        if (message.startsWith("ERROR ")) {
            showMessage(message.substring(6));
            return;
        }

        if (message === "STARTED") {
            showMessage("Игра началась!");
        }
    };

    socket.onclose = () => {
        document.getElementById("connectionStatus").textContent =
            "Соединение закрыто";

        document.getElementById("connectButton").disabled = false;
        document.getElementById("disconnectButton").disabled = true;

        myColor = null;
        currentPlayer = null;
        gameStatus = "waiting";

        document.getElementById("myColor").textContent = "—";
        updateGameStatus();
    };

    socket.onerror = () => {
        showMessage("Ошибка подключения к WebSocket");
    };
}

function disconnect() {
    if (socket) {
        socket.close();
    }
}

document.getElementById("connectButton")
    .addEventListener("click", connect);

document.getElementById("disconnectButton")
    .addEventListener("click", disconnect);

renderBoard(
    Array.from({ length: 6 }, () => Array(7).fill(null))
);
