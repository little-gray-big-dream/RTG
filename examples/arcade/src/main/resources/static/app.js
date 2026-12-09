const $ = id => document.getElementById(id);
const titles = { 'tic-tac-toe': '井字棋', sprint: '百米竞速' };
const errors = {
  ROOM_NOT_FOUND: '房间不存在或已结束', ROOM_UNAVAILABLE: '房间已满或已开局',
  INVALID_TOKEN: '座位保留时间已结束', SEAT_ONLINE: '这个座位正在另一连接中使用',
  NOT_YOUR_TURN: '请等对方落子', CELL_OCCUPIED: '这个位置已有棋子',
  ROOM_INACTIVE: '当前对局已暂停或结束'
};
const storageKey = 'rtg.v1.seat';
let socket, state, pendingSeq = 0, busy = false, retryResume = 0;
let ticket = JSON.parse(sessionStorage.getItem(storageKey) || 'null');

function clearSeat() {
  ticket = null;
  state = null;
  pendingSeq = 0;
  sessionStorage.removeItem(storageKey);
}

function send(message) {
  if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
}

function connect() {
  socket = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws/v1`);
  socket.onopen = () => {
    $('connection').textContent = '已连接';
    if (ticket) {
      busy = true;
      send({ op: 'resume', room: ticket.room, token: ticket.token });
    }
    render();
  };
  socket.onclose = () => {
    $('connection').textContent = '连接中断，正在重连';
    busy = false;
    pendingSeq = 0;
    render();
    setTimeout(connect, 1000);
  };
  socket.onmessage = ({ data }) => {
    const msg = JSON.parse(data);
    if (msg.type === 'joined') {
      ticket = { room: msg.room, token: msg.token };
      sessionStorage.setItem(storageKey, JSON.stringify(ticket));
      retryResume = 0;
      $('error').textContent = '';
    } else if (msg.type === 'state') {
      state = msg;
      if (state.lastSeq >= pendingSeq) pendingSeq = 0;
      busy = false;
    } else if (msg.type === 'left') {
      clearSeat();
      busy = false;
      $('error').textContent = '';
    } else if (msg.type === 'error') {
      if (msg.code === 'SEAT_ONLINE' && ticket && retryResume++ < 3) {
        const currentSocket = socket;
        setTimeout(() => {
          if (ticket && socket === currentSocket) send({ op: 'resume', ...ticket });
        }, 300);
        return;
      }
      if (ticket && ['INVALID_TOKEN', 'ROOM_NOT_FOUND', 'SEAT_ONLINE'].includes(msg.code)) clearSeat();
      $('error').textContent = errors[msg.code] || msg.code;
      busy = false;
      pendingSeq = 0;
    }
    render();
  };
}

function command(message) {
  busy = true;
  $('error').textContent = '';
  send(message);
  render();
}

function input(action) {
  if (pendingSeq || !state || state.phase !== 'PLAYING' || state.paused) return;
  pendingSeq = state.lastSeq + 1;
  send({ op: 'input', seq: pendingSeq, action });
  render();
}

for (const op of ['create', 'match']) {
  $(op).onclick = () => command({ op, game: document.querySelector('input[name=game]:checked').value });
}
$('join').onsubmit = event => {
  event.preventDefault();
  command({ op: 'join', room: $('code').value.trim() });
};
$('ready').onclick = () => command({ op: 'ready' });
$('leave').onclick = () => command({ op: 'leave' });
$('boost').onclick = () => input({ boost: !state.game.boost[state.you] });
for (let cell = 0; cell < 9; cell++) {
  const button = document.createElement('button');
  button.setAttribute('aria-label', `第 ${cell + 1} 格`);
  button.onclick = () => input({ cell });
  $('board').append(button);
}

function statusText() {
  if (state.phase === 'WAITING') return '两位玩家都准备后开始';
  if (state.paused) return '对局暂停，等待玩家重连（座位保留 60 秒）';
  if (state.phase === 'FINISHED') {
    if (state.end === 'LEFT') return '有玩家退出，本局结束';
    if (state.end === 'TIMEOUT') return '重连超时，本局结束';
    if (state.game.winner < 0) return '本局平局';
    return state.game.winner === state.you ? '你赢了！' : '对方获胜';
  }
  if (state.gameId === 'sprint') return '冲刺消耗体力，恢复配速可以补充体力。';
  return state.game.turn === state.you ? '轮到你落子' : '等待对方落子';
}

function render() {
  const locked = busy || socket?.readyState !== WebSocket.OPEN;
  $('lobby').hidden = !!state;
  $('room').hidden = !state;
  for (const button of document.querySelectorAll('#lobby button')) button.disabled = locked;
  if (!state) return;
  $('room-code').textContent = `房号 ${state.room}`;
  $('title').textContent = titles[state.gameId] || state.gameId;
  $('seats').replaceChildren(...state.seats.map((member, seat) => {
    const tag = document.createElement('span');
    const who = `P${seat + 1}${seat === state.you ? '（你）' : ''}`;
    const label = !member ? '空位' : !member.online ? '掉线' : member.ready ? '已准备' : '已入座';
    tag.textContent = `${who} · ${label}`;
    return tag;
  }));
  $('status').textContent = statusText();
  $('leave').disabled = locked;
  $('ready').hidden = state.phase !== 'WAITING';
  $('ready').disabled = locked || state.seats[state.you].ready;
  const playing = !locked && !pendingSeq && !state.paused && state.phase === 'PLAYING';
  $('board').hidden = !state.game || state.gameId !== 'tic-tac-toe';
  $('race').hidden = !state.game || state.gameId !== 'sprint';
  if (!$('board').hidden) {
    Array.from($('board').children).forEach((button, cell) => {
      const mark = state.game.board[cell];
      button.textContent = ['', '×', '○'][mark];
      button.disabled = !playing || mark !== 0 || state.game.turn !== state.you;
    });
  }
  if (!$('race').hidden) {
    document.querySelectorAll('.track').forEach((track, seat) => {
      const distance = Math.min(state.game.goal, state.game.distance[seat]);
      track.querySelector('span').textContent = `P${seat + 1} · ${distance} 米`;
      track.querySelector('progress').value = distance;
    });
    $('energy').textContent = `体力 ${state.game.energy[state.you]}`;
    $('boost').textContent = state.game.boost[state.you] ? '恢复配速' : '开始冲刺';
    $('boost').disabled = !playing;
  }
}

connect();
setInterval(() => send({ op: 'heartbeat' }), 20000);
render();
