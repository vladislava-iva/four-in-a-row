:- module(connection, [
    connect_to_server/3, send_command/2,
    read_server_line/2, close_connection/1
]).

:- use_module(library(socket)).
:- use_module(library(readutil)).
:- use_module(knowledge).

connect_to_server(Host, Port, conn(In, Out, Sock)) :-
    tcp_socket(Sock),
    tcp_connect(Sock, Host:Port),
    tcp_open_socket(Sock, In, Out),
    set_stream(In, encoding(utf8)),
    set_stream(Out, encoding(utf8)),
    bot_log('Соединение с ~w:~w установлено', [Host, Port]).

send_command(conn(_, Out, _), Text) :-
    format(Out, "~w~n", [Text]),
    flush_output(Out),
    bot_log('>> ~w', [Text]).

% Возвращает строку без пробелов и \r по краям, либо end_of_file
read_server_line(conn(In, _, _), Line) :-
    read_line_to_string(In, Raw),
    (   Raw == end_of_file
    ->  Line = end_of_file
    ;   split_string(Raw, "", "\r ", [Line])
    ).

close_connection(conn(In, Out, Sock)) :-
    catch(close(In), _, true),
    catch(close(Out), _, true),
    catch(tcp_close_socket(Sock), _, true).