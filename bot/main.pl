:- module(bot_main, []).

:- use_module(library(main)).
:- use_module(connection).
:- use_module(parser).
:- use_module(knowledge).
:- use_module(strategy).

:- catch(set_stream(user_output, encoding(utf8)), _, true).
:- initialization(main, main).

% Запуск:
%   swipl main.pl PrologBot 127.0.0.1 5050
%   swipl main.pl PrologBot 127.0.0.1 5050 <RoomId>
main(Argv) :-
    parse_args(Argv, Name, Host, Port, RoomId),
    run_bot(Name, Host, Port, RoomId).

parse_args([Name, Host, PortAtom, RoomId | _], Name, Host, Port, RoomId) :- !,
    atom_number(PortAtom, Port).
parse_args([Name, Host, PortAtom], Name, Host, Port, none) :- !,
    atom_number(PortAtom, Port).
parse_args([Name], Name, '127.0.0.1', 5050, none) :- !.
parse_args([], 'PrologBot', '127.0.0.1', 5050, none).

run_bot(Name, Host, Port, RoomId) :-
    reset_knowledge,
    set_fact(bot_name(Name)),
    (   catch(connect_to_server(Host, Port, Conn), E,
              ( bot_log('Не удалось подключиться: ~w', [E]), fail ))
    ->  (   RoomId == none
        ->  format(string(Join), "JOIN ~w", [Name])
        ;   format(string(Join), "JOIN_BOT ~w ~w", [RoomId, Name])
        ),
        send_command(Conn, Join),
        session(Conn, Result),
        bot_log('Работа бота завершена: ~w', [Result]),
        close_connection(Conn)
    ;   true
    ).

% Цикл чтения: читаем строку, разбираем DCG, реагируем
session(Conn, Result) :-
    read_server_line(Conn, Line),
    (   Line == end_of_file
    ->  Result = connection_lost
    ;   Line == ""
    ->  session(Conn, Result)
    ;   string_codes(Line, Codes),
        (   phrase(server_message(Msg), Codes)
        ->  handle_message(Msg, Conn, Action)
        ;   bot_log('Непонятная строка: ~w', [Line]),
            Action = continue
        ),
        (   Action == continue
        ->  session(Conn, Result)
        ;   Action = stop(Result)
        )
    ).

handle_message(connected, _, continue) :- !,
    bot_log('Сервер на связи', []).

handle_message(welcome(C), _, continue) :- !,
    set_fact(my_color(C)),
    bot_log('Подключён как игрок ~w', [C]).

handle_message(started, _, continue) :- !,
    bot_log('Игра началась', []).

handle_message(player_joined, _, continue) :- !,
    bot_log('Соперник подключился', []).

handle_message(player_left, _, stop(opponent_left)) :- !,
    bot_log('Соперник покинул игру', []).

handle_message(state(map(KV)), Conn, continue) :- !,
    apply_state(map(KV)),
    print_board,
    maybe_play(Conn).

handle_message(win(C), Conn, continue) :- !,
    my_color(Me),
    (   C == Me
    ->  bot_log('Я победил!', [])
    ;   bot_log('Победил соперник', [])
    ),
    leave(Conn).

handle_message(draw, Conn, continue) :- !,
    bot_log('Ничья', []),
    leave(Conn).

handle_message(error(T), Conn, Action) :- !,
    bot_log('Ошибка сервера: ~w', [T]),
    (   \+ my_color(_)
    ->  Action = stop(join_failed)
    ;   register_error(N),
        (   N >= 10
        ->  Action = stop(too_many_errors)
        ;   send_command(Conn, "STATE"),
            Action = continue
        )
    ).

handle_message(bye, _, stop(bye)) :- !.

handle_message(Other, _, continue) :-
    bot_log('Необработанное сообщение: ~w', [Other]).

% Ход бота: только если сейчас его очередь по базе фактов
maybe_play(Conn) :-
    (   is_my_turn
    ->  human_pause,
        (   choose_column(Col)
        ->  Cmd is Col + 1,
            format(string(Text), "MOVE ~w", [Cmd]),
            send_command(Conn, Text)
        ;   bot_log('Нет допустимых ходов', [])
        )
    ;   true
    ).

leave(Conn) :-
    sleep(0.3),
    send_command(Conn, "QUIT").

% Эмуляция живого игрока: случайная задержка «на раздумья»
human_pause :-
    Delay is 1.0 + random_float * 1.5,
    sleep(Delay).