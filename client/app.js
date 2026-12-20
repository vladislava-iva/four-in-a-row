let socket = null;
let myName = "";
let myColor = null;
let currentPlayer = null;
let gameStatus = "waiting";
let selectedMode = "human";
let needBotSpawn = false;
let serverResetReady = false;
let reconnectPending = false;

const boardElement = document.getElementById("board");
const columnButtons = document.getElementById("columnButtons");
const messageElement = document.getElementById("message");
const newGameButton = document.getElementById("newGameButton");
const gameModeSelect = document.getElementById("gameMode");
const playerNameInput = document.getElementById("playerName");

function showMessage(message) {
    messageElement.textContent = message;
}

function emptyBoard() {
    return Array.from({ length: 6 }, () => Array(7).fill(null));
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
        statusElement.textContent =
            selectedMode === "bot" && socket && socket.readyState === WebSocket.OPEN
                ? "Подключение бота..."
                : "Ожидание второго игрока";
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

function syncColorFromState(message) {
    const entries = [...message.matchAll(/\{([^{}]+)\}/g)];
    for (const entry of entries) {
        const body = entry[1];
        const nameMatch = body.match(/:name "([^"]*)"/);
        const colorMatch = body.match(/:color :(red|yellow)/);
        if (nameMatch && colorMatch && nameMatch[1] === myName) {
            myColor = colorMatch[1];
            document.getElementById("myColor").textContent =
                myColor === "red" ? "Красный" : "Жёлтый";
            break;
        }
    }
}

function requestBotIfNeeded() {
    if (
        selectedMode === "bot" &&
        needBotSpawn &&
        gameStatus === "waiting" &&
        socket &&
        socket.readyState === WebSocket.OPEN
    ) {
        needBotSpawn = false;
        const botName = myName === "PrologBot" ? "PrologBot2" : "PrologBot";
        socket.send("SPAWN_BOT " + botName);
    }
}

function handleState(message) {
    syncColorFromState(message);

    const statusMatch = message.match(/:status :(waiting|playing|won|draw)/);
    const incomingStatus = statusMatch ? statusMatch[1] : null;

    if ((gameStatus === "won" || gameStatus === "draw") && incomingStatus === "waiting") {
        serverResetReady = true;
        return;
    }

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
    if (incomingStatus) {
        gameStatus = incomingStatus;
    }
    if (gameStatus === "playing") {
        needBotSpawn = false;
        newGameButton.style.display = "none";
        serverResetReady = false;
    } else if (gameStatus === "won" || gameStatus === "draw") {
        needBotSpawn = false;
        newGameButton.style.display = "inline-block";
    }
    requestBotIfNeeded();
    updateGameStatus();
}

function connect() {
    const name = playerNameInput.value.trim();
    if (!name) {
        showMessage("Введите имя игрока");
        return;
    }
    myName = name;
    selectedMode = gameModeSelect.value;
    needBotSpawn = (selectedMode === "bot");
    serverResetReady = false;
    newGameButton.style.display = "none";
    showMessage("");

    socket = new WebSocket("ws://localhost:8080");
    socket.onopen = () => {
        document.getElementById("connectionStatus").textContent =
            "Подключено к серверу";
        document.getElementById("connectButton").disabled = true;
        document.getElementById("disconnectButton").disabled = false;
        playerNameInput.disabled = true;
        gameModeSelect.disabled = true;
        if (selectedMode === "human") {
            socket.send("STOP_BOT");
        }
        socket.send("JOIN " + myName);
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
            needBotSpawn = false;
            const winner = message.split(" ")[1];
            showMessage(winner === myColor.toUpperCase()
                ? "Вы победили!"
                : "Победил соперник!");
            newGameButton.style.display = "inline-block";
            updateGameStatus();
            return;
        }
        if (message === "DRAW") {
            gameStatus = "draw";
            needBotSpawn = false;
            showMessage("Ничья!");
            newGameButton.style.display = "inline-block";
            updateGameStatus();
            return;
        }
        if (message === "PLAYER_LEFT") {
            if (gameStatus !== "won" && gameStatus !== "draw") {
                showMessage("Соперник покинул игру");
            }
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
        playerNameInput.disabled = false;
        gameModeSelect.disabled = false;
        newGameButton.style.display = "none";
        myColor = null;
        currentPlayer = null;
        gameStatus = "waiting";
        needBotSpawn = false;
        serverResetReady = false;
        document.getElementById("myColor").textContent = "—";
        updateGameStatus();

        if (reconnectPending) {
            reconnectPending = false;
            connect();
        }
    };
    socket.onerror = () => {
        showMessage("Ошибка подключения к WebSocket");
    };
}

function disconnect() {
    reconnectPending = false;
    needBotSpawn = false;
    if (socket) {
        socket.close();
    }
}

function startNewGame() {
    newGameButton.style.display = "none";
    showMessage("");
    if (selectedMode === "bot" && socket && socket.readyState === WebSocket.OPEN) {
        gameStatus = "waiting";
        needBotSpawn = true;
        serverResetReady = false;
        renderBoard(emptyBoard());
        requestBotIfNeeded();
        updateGameStatus();
    } else if (serverResetReady && socket && socket.readyState === WebSocket.OPEN) {
        gameStatus = "waiting";
        serverResetReady = false;
        renderBoard(emptyBoard());
        updateGameStatus();
    } else if (socket && socket.readyState === WebSocket.OPEN) {
        reconnectPending = true;
        socket.close();
    }
}

document.getElementById("connectButton")
    .addEventListener("click", connect);
document.getElementById("disconnectButton")
    .addEventListener("click", disconnect);
newGameButton.addEventListener("click", startNewGame);

renderBoard(emptyBoard());