// Bytes encoded by the real tiktok-live-proto v3 package; used to test LiveRelay's own decoder.
import * as v3 from 'tiktok-live-proto/v3';
import { writeFileSync } from 'node:fs';
const mk = (t, o) => Object.assign(v3[t].decode(new Uint8Array()), o);
const hex = (t, o) => Buffer.from(v3[t].encode(mk(t, o)).finish()).toString('hex');
const text = key => ({ key, defaultPattern: '', defaultFormat: undefined, pieces: [] });
const common = (id, key) => mk('CommonMessageData', { method: 'x', msgId: id, roomId: '7412345678901234567', createTime: '1790000000123', ...(key ? { displayText: text(key) } : {}) });
const user = mk('User', { id: '6987654321098765432', nickname: 'Aisyah 小雨', displayId: 'aisyah.live' });
const out = {}, tryAdd = (n, f) => { try { out[n] = f(); } catch (e) { out[n] = 'ERR ' + e.message; } };
tryAdd('gift', () => hex('WebcastGiftMessage', { common: common('7412345678901234999'), giftId: '5655', groupCount: 1, repeatCount: 17, comboCount: 17, repeatEnd: 1, groupId: '1790000000001', user, gift: mk('Gift', { id: '5655', combo: true, type: 1, diamondCount: 1, name: 'Rose' }) }));
tryAdd('follow', () => hex('WebcastSocialMessage', { common: common('7412345678901235000', 'pm_main_follow_message_viewer_2'), user, action: '1' }));
tryAdd('share', () => hex('WebcastSocialMessage', { common: common('7412345678901235001', 'pm_mt_guidance_share'), user, action: '3' }));
tryAdd('like', () => hex('WebcastLikeMessage', { common: common('7412345678901235002'), count: 15, total: '123456', user }));
tryAdd('viewers', () => hex('WebcastRoomUserSeqMessage', { common: common('7412345678901235003'), total: '321', totalUser: '9876' }));
tryAdd('subscribe', () => hex('WebcastSubNotifyMessage', { common: common('7412345678901235004'), user, subMonth: '3' }));
tryAdd('control', () => hex('WebcastControlMessage', { common: common('7412345678901235005'), action: 3 }));
tryAdd('chat', () => hex('WebcastChatMessage', { common: common('7412345678901235006'), user, content: 'Hai!' }));
tryAdd('member', () => hex('WebcastMemberMessage', { common: common('7412345678901235007'), user, memberCount: 5 }));
// Badges, gift pictures and new Super Fans.
const pic = u => mk('ImageModel', { urlList: [u] });
const badge = (sceneType, url, level) => mk('BadgeStruct', { displayType: 1, sceneType, image: mk('ImageBadge', { image: pic(url) }), ...(level ? { privilegeLogExtra: mk('PrivilegeLogExtra', { level }) } : {}) });
const fan = mk('User', { ...user, badgeList: [badge(10, 'https://p16-webcast.tiktokcdn.com/webcast-va/fans_badge_icon.png', '12'), badge(10, 'https://p16-webcast.tiktokcdn.com/webcast-va/super_fan_badge.png')] });
const sub = mk('User', { ...user, badgeList: [badge(4, 'https://p16-webcast.tiktokcdn.com/webcast-va/sub_1.png')] });
tryAdd('giftfan', () => hex('WebcastGiftMessage', { common: common('7412345678901235010'), giftId: '5655', groupCount: 1, repeatCount: 1, repeatEnd: 1, groupId: '1790000000002', user: fan, userIdentity: mk('UserIdentity', { isModeratorOfAnchor: true }),
  gift: mk('Gift', { id: '5655', combo: true, type: 1, diamondCount: 1, name: 'Rose', image: pic('https://p16-webcast.tiktokcdn.com/img/maliva/webcast-va/rose~tplv-obj.webp') }) }));
tryAdd('chatsub', () => hex('WebcastChatMessage', { common: common('7412345678901235011'), user: sub, content: 'Hai!' }));
tryAdd('chatidentity', () => hex('WebcastChatMessage', { common: common('7412345678901235012'), user, userIdentity: mk('UserIdentity', { isSubscriberOfAnchor: true }), content: 'Hai!' }));
tryAdd('superfan', () => hex('WebcastBarrageMessage', { common: common('7412345678901235013'), content: text('ttlive_superFan_commentNotif_superFanJoined'), user }));
tryAdd('superfantext', () => hex('WebcastBarrageMessage', { common: common('7412345678901235014'), commonBarrageContent: { ...text('ttlive_superFan_commentNotif_superFanJoined'), pieces: [mk('TextPiece', { type: 11, userValue: mk('TextPieceUser', { user }) })] } }));
tryAdd('barrage', () => hex('WebcastBarrageMessage', { common: common('7412345678901235015'), content: text('ttlive_userLevel_upgrade'), user }));
tryAdd('fetch', () => hex('ProtoMessageFetchResult', { messages: [mk('BaseProtoMessage', { method: 'WebcastChatMessage', payload: Buffer.from(out.chat, 'hex'), msgId: '7412345678901235006', isHistory: true })], cursor: 'cur-1', internalExt: 'ext-1', needAck: true, pushServer: 'wss://example.invalid/ws', now: '1790000000999', heartbeatDuration: '10000', routeParams: { a: '1', imprp: 'x y' } }));
tryAdd('push', () => hex('WebcastPushFrame', { seqId: '1', logId: '7412345678901235999', payloadEncoding: 'pb', payloadType: 'msg', payload: Buffer.from(out.fetch, 'hex') }));
tryAdd('hb', () => hex('HeartBeatMessage', { roomId: '7412345678901234567', sendPacketSeqId: '2' }));
tryAdd('enter', () => hex('WebcastImEnterRoomMessage', { roomId: '7412345678901234567', liveId: '12', identity: 'audience', enterUniqueId: '55', filterWelcomeMsg: '0' }));
writeFileSync(process.argv[2], Object.entries(out).map(([k, v]) => `${k}=${v}`).join('\n') + '\n');
for (const [k, v] of Object.entries(out)) console.log(k, v.startsWith('ERR') ? v : v.length / 2 + ' bytes');
