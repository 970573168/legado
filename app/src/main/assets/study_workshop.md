[剧本ID: work.review.01]
[标题: 把评审会提前]
=== 幕ID: start ===
[BGM: 雨声]
[背景] {room} You're about to leave the office. | 你正准备下班。
NPC(Maya): {request} Could we move tomorrow’s review up an hour? | 明天的评审会能提前一个小时吗？
> {ask} Let me check with the team first. | 我先问一下大家。 -> check
> {clarify} So we'd be starting at nine instead of ten? | 那就是九点开始，不是十点，对吗？ -> time

=== 幕ID: check ===
NPC(Maya): {deadline} Sure. Could you get back to me by five? | 可以。你能在五点前给我答复吗？
> {promise} I'll let you know as soon as I hear back. | 我一收到回复就告诉你。 -> finish
> {alternative} Would first thing tomorrow work? | 明天一早可以吗？ -> tomorrow

=== 幕ID: time ===
NPC(Maya): {confirm} Exactly. Does that work for you? | 没错。这个时间你方便吗？
> {yes} That works for me. I'll double-check with the others. | 我没问题。我再跟其他人确认一下。 -> finish
> {no} I'm tied up until ten. Could we keep the original time? | 我十点前都抽不开身，能按原定时间开吗？ -> keep

=== 幕ID: finish ===
NPC(Maya): {thanks} Thanks. I'll hold off on updating the invite until I hear from you. | 谢谢。我等你回复后再更新会议邀请。
[结束]

=== 幕ID: tomorrow ===
NPC(Maya): {reply} That’s fine. Just let me know before eight. | 可以，八点前告诉我就行。
[结束]

=== 幕ID: keep ===
NPC(Maya): {stay} Of course. Let's stick with ten, then. | 当然可以，那就还是十点吧。
[结束]
