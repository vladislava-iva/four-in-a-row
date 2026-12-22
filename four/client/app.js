let socket = null;
let myRole = null;
let myColor = null;
let currentRoomId = null;
let currentPlayer = null;
let currentWinner = null;
let gameStatus = "waiting";
let playerCount = 0;
let spectatorCount = 0;
let roomHasBot = false;
let roomHadBot = false;
let autoInviteBotOnJoin = false;
let inviteBotPending = false;

let rooms = [];
let readingRoomList = false;

const boardElement = document.getElementById("board");
const columnButtons = document.getElementById("columnButtons");
const messageElement = document.getElementById("message");
const inviteBotButton = document.getElementById("inviteBotButton");
const newGameButton = document.getElementById("newGameButton");

function showMessage(text) {
    messageElement.textContent = text || "";
}

function sendCommand(command) {
    if (!socket || socket.readyState !== WebSocket.OPEN) {
        showMessage("Нет подключения к серверу");
        return false;
    }
    socket.send(command);
    return true;
}

function getPlayerName() {
    return document.getElementById("playerName").value.trim();
}

function getBotName() {
    return getPlayerName() === "PrologBot" ? "PrologBot2" : "PrologBot";
}

function encodeToken(text) {
    return encodeURIComponent(text);
}

function decodeToken(text) {
    try {
        return decodeURIComponent(text.replace(/\+/g, " "));
    } catch (_) {
        return text;
    }
}

function connect() {
    if (socket &&
        (socket.readyState === WebSocket.OPEN ||
         socket.readyState === WebSocket.CONNECTING)) {
        return;
    }

    const name = getPlayerName();
    if (!name) {
        showMessage("Введите имя");
        return;
    }

    socket = new WebSocket("ws://127.0.0.1:8080");

    socket.onopen = () => {
        document.getElementById("connectionStatus").textContent =
            "Подключено к серверу";
        document.getElementById("connectButton").disabled = true;
        document.getElementById("disconnectButton").disabled = false;
        document.getElementById("playerName").disabled = true;
        document.getElementById("lobby").hidden = false;
        document.getElementById("createRoomButton").disabled = false;
        document.getElementById("createBotRoomButton").disabled = false;
        showMessage("");

        sendCommand("LIST_ROOMS");
    };

    socket.onmessage = event => {
        handleServerMessage(String(event.data));
    };

    socket.onerror = () => {
        showMessage("Ошибка WebSocket-подключения");
    };

    socket.onclose = () => {
        document.getElementById("connectionStatus").textContent =
            "Соединение закрыто";
        document.getElementById("connectButton").disabled = false;
        document.getElementById("disconnectButton").disabled = true;
        document.getElementById("playerName").disabled = false;
        document.getElementById("createRoomButton").disabled = true;
        document.getElementById("createBotRoomButton").disabled = true;
        document.getElementById("lobby").hidden = true;
        document.getElementById("roomPanel").hidden = true;

        socket = null;
        myRole = null;
        myColor = null;
        currentRoomId = null;
        currentPlayer = null;
        gameStatus = "waiting";
        roomHasBot = false;
        roomHadBot = false;
        autoInviteBotOnJoin = false;
        inviteBotPending = false;

        updateGameStatus();
    };
}

function disconnect() {
    if (socket) {
        socket.close();
    }
}

function createRoom(withBot) {
    const playerName = getPlayerName();
    const input = document.getElementById("roomName");
    const defaultTitle = withBot
        ? `Игра ${playerName} с ботом`
        : `Игра ${playerName}`;
    const roomName = input.value.trim() || defaultTitle;

    autoInviteBotOnJoin = Boolean(withBot);
    sendCommand(
        `CREATE_ROOM ${encodeToken(roomName)} ${encodeToken(playerName)}`
    );
}

function inviteBot() {
    if (!currentRoomId || myRole !== "player") return;
    inviteBotPending = true;
    updateRoomActionButtons();
    showMessage("Запуск Prolog-бота...");
    sendCommand(`SPAWN_BOT ${currentRoomId} ${getBotName()}`);
}

function startNewGame() {
    if (!currentRoomId || myRole !== "player") return;
    showMessage("");
    if (roomHadBot) {
        inviteBotPending = true;
        updateRoomActionButtons();
        sendCommand(`RESTART_BOT_GAME ${currentRoomId} ${getBotName()}`);
    } else {
        sendCommand("NEW_GAME");
    }
}

function joinRoom(roomId) {
    autoInviteBotOnJoin = false;
    const name = getPlayerName();
    sendCommand(`JOIN_ROOM ${roomId} ${encodeToken(name)}`);
}

function watchRoom(roomId) {
    autoInviteBotOnJoin = false;
    const name = getPlayerName();
    sendCommand(`WATCH_ROOM ${roomId} ${encodeToken(name)}`);
}

function leaveRoom() {
    if (currentRoomId && myRole === "player" && (roomHasBot || inviteBotPending)) {
        sendCommand(`STOP_BOT ${currentRoomId}`);
    }
    inviteBotPending = false;
    autoInviteBotOnJoin = false;
    sendCommand("LEAVE_ROOM");
}

function renderRooms() {
    const list = document.getElementById("roomsList");
    list.innerHTML = "";

    if (rooms.length === 0) {
        list.textContent = "Комнат пока нет. Создайте первую.";
        return;
    }

    for (const room of rooms) {
        const card = document.createElement("article");
        card.className = "room-card";

        const details = document.createElement("div");
        details.className = "room-details";

        const title = document.createElement("strong");
        title.textContent = room.hasBot ? `${room.name} (с ботом)` : room.name;

        const info = document.createElement("p");
        info.textContent =
            `${statusText(room.status)} · ` +
            `${room.playerCount}/2 игроков · ` +
            `${room.spectatorCount} зрителей`;

        details.appendChild(title);
        details.appendChild(info);

        const actions = document.createElement("div");
        actions.className = "room-actions";

        const playButton = document.createElement("button");
        playButton.textContent = "Играть";
        playButton.disabled = room.playerCount >= 2;
        playButton.addEventListener("click", () => joinRoom(room.id));

        const watchButton = document.createElement("button");
        watchButton.textContent = "Наблюдать";
        watchButton.className = "secondary";
        watchButton.addEventListener("click", () => watchRoom(room.id));

        actions.appendChild(playButton);
        actions.appendChild(watchButton);
        card.appendChild(details);
        card.appendChild(actions);
        list.appendChild(card);
    }
}

function statusText(status) {
    switch (status) {
        case "waiting": return "Ожидание второго игрока";
        case "playing": return "Игра идёт";
        case "won": return "Игра завершена";
        case "draw": return "Ничья";
        default: return status;
    }
}

function handleServerMessage(message) {
    if (message === "CONNECTED") {
        return;
    }

    if (message === "ROOMS_BEGIN") {
        readingRoomList = true;
        rooms = [];
        return;
    }

    if (message === "ROOMS_END") {
        readingRoomList = false;
        renderRooms();
        return;
    }

    if (readingRoomList && message.startsWith("ROOM ")) {
        const match =
            message.match(/^ROOM (\S+) (\S+) (\w+) (\d+) (\d+)(?: (true|false))?$/);

        if (match) {
            rooms.push({
                id: match[1],
                name: decodeToken(match[2]),
                status: match[3],
                playerCount: Number(match[4]),
                spectatorCount: Number(match[5]),
                hasBot: match[6] === "true"
            });
        }
        return;
    }

    if (message.startsWith("ROOM_JOINED ")) {
        handleRoomJoined(message);
        return;
    }

    if (message.startsWith("ROOM_STATE ")) {
        handleRoomState(message);
        return;
    }

    if (message.startsWith("CHAT ")) {
        handleChatMessage(message);
        return;
    }

    if (message === "LEFT_ROOM") {
        currentRoomId = null;
        myRole = null;
        myColor = null;
        currentPlayer = null;
        currentWinner = null;
        gameStatus = "waiting";
        roomHasBot = false;
        roomHadBot = false;
        inviteBotPending = false;

        document.getElementById("roomPanel").hidden = true;
        document.getElementById("lobby").hidden = false;
        showMessage("Вы вернулись в лобби");
        updateGameStatus();
        sendCommand("LIST_ROOMS");
        return;
    }

    if (message.startsWith("ERROR ")) {
        inviteBotPending = false;
        autoInviteBotOnJoin = false;
        updateRoomActionButtons();
        showMessage(message.substring(6));
        return;
    }

    if (message === "BYE") {
        disconnect();
    }
}

function handleRoomJoined(message) {
    const match =
        message.match(/^ROOM_JOINED (\S+) (player|spectator) (RED|YELLOW|-)$/);

    if (!match) {
        showMessage("Не удалось прочитать ответ сервера о комнате");
        return;
    }

    currentRoomId = match[1];
    myRole = match[2];
    myColor = match[3] === "-" ? null : match[3].toLowerCase();
    inviteBotPending = false;

    const room = rooms.find(item => item.id === currentRoomId);
    document.getElementById("roomTitle").textContent =
        room ? room.name : `Комната ${currentRoomId}`;

    document.getElementById("roleLabel").textContent =
        myRole === "player"
            ? `Вы игрок, цвет: ${colorText(myColor)}`
            : "Вы наблюдатель. Вы можете смотреть игру и писать в чат.";

    document.getElementById("lobby").hidden = true;
    document.getElementById("roomPanel").hidden = false;
    document.getElementById("chatMessages").innerHTML = "";

    showMessage("");
    updateRoomActionButtons();
    renderColumnButtons();

    if (autoInviteBotOnJoin && myRole === "player") {
        autoInviteBotOnJoin = false;
        inviteBot();
    }
}

function colorText(color) {
    if (color === "red") return "красный";
    if (color === "yellow") return "жёлтый";
    return "—";
}

function updateRoomActionButtons() {
    const canInviteBot =
        myRole === "player" &&
        gameStatus === "waiting" &&
        playerCount < 2;

    inviteBotButton.hidden = !canInviteBot;
    inviteBotButton.disabled = inviteBotPending;
    inviteBotButton.textContent = inviteBotPending
        ? "Подключение бота..."
        : "Пригласить бота";

    const canRestart =
        myRole === "player" &&
        (gameStatus === "won" || gameStatus === "draw");

    newGameButton.hidden = !canRestart;
    newGameButton.disabled = inviteBotPending;
}

function handleRoomState(message) {
    const payload = message.substring("ROOM_STATE ".length);

    const nameMatch = payload.match(/:name\s+"([^"]*)"/);
    if (nameMatch) {
        document.getElementById("roomTitle").textContent = nameMatch[1];
    }

    const boardMatch = payload.match(/:board\s+(\[\[.*?\]\])/);
    if (boardMatch) {
        const rows = [
            ...boardMatch[1].matchAll(
                /\[(?:nil|:red|:yellow)(?:\s+(?:nil|:red|:yellow))*\]/g
            )
        ];

        const board = rows.map(row =>
            row[0].slice(1, -1).trim().split(/\s+/).map(cell => {
                if (cell === ":red") return "red";
                if (cell === ":yellow") return "yellow";
                return null;
            })
        );

        if (board.length === 6) {
            renderBoard(board);
        }
    }

    const playerMatch =
        payload.match(/:current-player\s+:(red|yellow)/);
    if (playerMatch) {
        currentPlayer = playerMatch[1];
    }

    const statusMatch =
        payload.match(/:status\s+:(waiting|playing|won|draw)/);
    if (statusMatch) {
        gameStatus = statusMatch[1];
    }

    const winnerMatch =
        payload.match(/:winner\s+:(red|yellow)/);
    currentWinner = winnerMatch ? winnerMatch[1] : null;

    const playersMatch = payload.match(/:player-count\s+(\d+)/);
    if (playersMatch) {
        playerCount = Number(playersMatch[1]);
    }

    const spectatorsMatch = payload.match(/:spectator-count\s+(\d+)/);
    if (spectatorsMatch) {
        spectatorCount = Number(spectatorsMatch[1]);
    }

    roomHasBot = /:has-bot\s+true/.test(payload);
    roomHadBot = /:had-bot\s+true/.test(payload);

    if (gameStatus === "playing") {
        inviteBotPending = false;
        showMessage("");
    }

    const botNote = roomHasBot ? " (с ботом)" : "";
    document.getElementById("roomMembers").textContent =
        `Игроков: ${playerCount}/2${botNote} · Зрителей: ${spectatorCount}`;

    updateRoomActionButtons();
    updateGameStatus();
}

function updateGameStatus() {
    const statusElement = document.getElementById("gameStatus");

    if (gameStatus === "waiting") {
        statusElement.textContent = inviteBotPending
            ? "Подключение Prolog-бота..."
            : "Ожидание второго игрока";
    } else if (gameStatus === "playing") {
        if (myRole === "player" && currentPlayer === myColor) {
            statusElement.textContent = "Ваш ход!";
        } else {
            statusElement.textContent =
                `Ход игрока: ${colorText(currentPlayer)}`;
        }
    } else if (gameStatus === "won") {
        if (myRole === "player" && currentWinner) {
            statusElement.textContent = currentWinner === myColor
                ? `Вы победили! (${colorText(currentWinner)})`
                : `Победил соперник (${colorText(currentWinner)})`;
        } else {
            statusElement.textContent = currentWinner
                ? `Победил ${colorText(currentWinner)}`
                : "Игра завершена";
        }
    } else if (gameStatus === "draw") {
        statusElement.textContent = "Ничья!";
    }

    renderColumnButtons();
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
}

function renderColumnButtons() {
    columnButtons.innerHTML = "";

    for (let column = 1; column <= 7; column++) {
        const button = document.createElement("button");
        button.textContent = "↓";
        button.setAttribute("aria-label", `Ход в столбец ${column}`);

        const myTurn =
            myRole === "player" &&
            gameStatus === "playing" &&
            currentPlayer === myColor;

        button.disabled =
            !socket ||
            socket.readyState !== WebSocket.OPEN ||
            !myTurn;

        button.addEventListener("click", () => {
            sendCommand(`MOVE ${column}`);
        });

        columnButtons.appendChild(button);
    }
}

function handleChatMessage(message) {
    const match = message.match(/^CHAT (\S+) (\S+)$/);
    if (!match) return;

    const name = decodeToken(match[1]);
    const text = decodeToken(match[2]);

    const item = document.createElement("li");
    item.textContent = `${name}: ${text}`;

    const list = document.getElementById("chatMessages");
    list.appendChild(item);
    list.scrollTop = list.scrollHeight;
}

function sendChat() {
    const input = document.getElementById("chatInput");
    const text = input.value.trim();

    if (!text) return;
    if (!currentRoomId) {
        showMessage("Сначала войдите в комнату");
        return;
    }

    if (sendCommand(`CHAT ${encodeToken(text)}`)) {
        input.value = "";
    }
}

document.getElementById("connectButton")
    .addEventListener("click", connect);

document.getElementById("disconnectButton")
    .addEventListener("click", disconnect);

document.getElementById("createRoomButton")
    .addEventListener("click", () => createRoom(false));

document.getElementById("createBotRoomButton")
    .addEventListener("click", () => createRoom(true));

inviteBotButton.addEventListener("click", inviteBot);
newGameButton.addEventListener("click", startNewGame);

document.getElementById("leaveRoomButton")
    .addEventListener("click", leaveRoom);

document.getElementById("sendChatButton")
    .addEventListener("click", sendChat);

document.getElementById("chatInput")
    .addEventListener("keydown", event => {
        if (event.key === "Enter") sendChat();
    });

renderBoard(
    Array.from({ length: 6 }, () => Array(7).fill(null))
);