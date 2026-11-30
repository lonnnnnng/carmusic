package com.lonng.carmusic.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lonng.carmusic.MusicApplication
import com.lonng.carmusic.account.*
import com.lonng.carmusic.lyric.LrcParser
import com.lonng.carmusic.model.*
import com.lonng.carmusic.playback.*
import com.lonng.carmusic.source.*
import kotlinx.coroutines.*

private enum class Page(val title:String,val icon:ImageVector) {
    SEARCH("搜索",Icons.Rounded.Search),RANK("榜单",Icons.Rounded.Leaderboard),LISTS("歌单",Icons.AutoMirrored.Rounded.QueueMusic),MY("我的",Icons.Rounded.FavoriteBorder),ACCOUNTS("账号",Icons.Rounded.PersonOutline)
}
private val CarColors=darkColorScheme(primary=Color(0xffFF5264),onPrimary=Color(0xff101215),secondaryContainer=Color(0xff392429),onSecondaryContainer=Color(0xffFF9AA5),background=Color(0xff101215),surface=Color(0xff1A1E23),surfaceVariant=Color(0xff252B32),onSurface=Color(0xffF3F4F6),onSurfaceVariant=Color(0xffB7BFC8))

@Composable
fun CarMusicApp(app:MusicApplication) {
    MaterialTheme(colorScheme=CarColors,typography=Typography(bodyLarge=androidx.compose.ui.text.TextStyle(fontSize=18.sp),bodyMedium=androidx.compose.ui.text.TextStyle(fontSize=15.sp),titleLarge=androidx.compose.ui.text.TextStyle(fontSize=24.sp,fontWeight=FontWeight.SemiBold))) {
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) { CarContent(app) }
    }
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun CarContent(app:MusicApplication) {
    val session=app.playbackSession
    val scope=rememberCoroutineScope()
    var page by rememberSaveable{mutableStateOf(Page.SEARCH)}
    var platform by rememberSaveable{mutableStateOf("kw")}
    var searchPlatform by rememberSaveable{mutableStateOf<String?>(null)}
    var query by rememberSaveable{mutableStateOf("")}
    var submittedQuery by rememberSaveable{mutableStateOf("")}
    var songs by remember{mutableStateOf<List<MusicItem>>(emptyList())}
    var lists by remember{mutableStateOf<List<OnlineListInfo>>(emptyList())}
    var detail by remember{mutableStateOf<OnlineListInfo?>(null)}
    var loading by remember{mutableStateOf(false)}
    var queueLoading by remember{mutableStateOf(false)}
    var wholeListJob by remember{mutableStateOf<Job?>(null)}
    var error by remember{mutableStateOf("")}
    var number by remember{mutableIntStateOf(0)}
    var hasMore by remember{mutableStateOf(false)}
    var request by remember{mutableStateOf<Job?>(null)}
    var generation by remember{mutableLongStateOf(0)}
    var playerOpen by rememberSaveable{mutableStateOf(false)}
    var queueOpen by remember{mutableStateOf(false)}
    var login by remember{mutableStateOf<Platform?>(null)}
    val accountStates by app.accounts.accounts.collectAsStateWithLifecycle()
    val playMessage by session.message.collectAsStateWithLifecycle()
    val queue by session.queue.state.collectAsStateWithLifecycle()
    val engine by session.player.state.collectAsStateWithLifecycle()
    val restoredPosition by session.restoredPosition.collectAsStateWithLifecycle()
    val intentVersion by session.intentVersion.collectAsStateWithLifecycle()
    val displayedEngine=if(engine.currentUrl==null)engine.copy(currentPositionMs=restoredPosition) else engine
    val playback by session.controller.state.collectAsStateWithLifecycle()
    val track=(playback as? PlaybackUiState.Playing)?.displayMusic ?: queue.current
    val context=LocalContext.current

    fun load(reset:Boolean=true) {
        request?.cancel();val ticket=++generation
        val targetPage=if(reset)1 else number+1
        val selectedPage=page;val selectedPlatform=platform;val selectedDetail=detail;val keyword=submittedQuery;val filter=searchPlatform
        if(reset){songs=emptyList();lists=emptyList();number=0;hasMore=false}
        error="";loading=true
        request=scope.launch {
            try {
                session.ready.await()
                when {
                    selectedDetail!=null->{
                        val result=withContext(Dispatchers.IO){app.platforms.tracks(selectedDetail,targetPage)}
                        if(ticket==generation){songs=(songs+result.list).distinctBy{it.playbackIdentityKey()};hasMore=result.page<result.allPage}
                    }
                    selectedPage==Page.SEARCH->{
                        if(keyword.isBlank()){hasMore=false;return@launch}
                        val result=withContext(Dispatchers.IO){app.platforms.search(keyword,filter,targetPage)}
                        if(ticket==generation){songs=(songs+result.songs).distinctBy{it.playbackIdentityKey()};error=result.errors.joinToString("；");hasMore=result.hasMore}
                    }
                    selectedPage==Page.MY->{
                        val result=withContext(Dispatchers.IO){app.platforms.personal(selectedPlatform,targetPage)}
                        if(ticket==generation){lists=(lists+result).distinctBy{it.id};hasMore=result.isNotEmpty()}
                    }
                    selectedPage==Page.RANK || selectedPage==Page.LISTS->{
                        val result=withContext(Dispatchers.IO){app.platforms.lists(selectedPlatform,if(selectedPage==Page.RANK)OnlineListType.LEADERBOARD else OnlineListType.SONG_LIST)}
                        if(ticket==generation){lists=result;hasMore=false}
                    }
                }
                if(ticket==generation)number=targetPage
            }catch(e:CancellationException){throw e}catch(e:Exception){if(ticket==generation)error=PlaybackSession.safeMessage(e)}
            finally {if(ticket==generation)loading=false}
        }
    }
    LaunchedEffect(page,platform,searchPlatform,detail,submittedQuery,accountStates.mapValues{it.value.savedAt}) {
        wholeListJob?.cancel();queueLoading=false
        if(page!=Page.ACCOUNTS)load() else {request?.cancel();generation++;loading=false;error=""}
    }
    LaunchedEffect(intentVersion){wholeListJob?.cancel();queueLoading=false}
    DisposableEffect(Unit){onDispose{request?.cancel()}}
    BackHandler(playerOpen || detail!=null) {if(playerOpen)playerOpen=false else detail=null}

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding().padding(horizontal=12.dp,vertical=8.dp)) {
        Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Column(Modifier.width(112.dp).fillMaxHeight(),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) { items(Page.entries){ item ->
                    val selected=page==item && !playerOpen
                    Surface(onClick={page=item;detail=null;playerOpen=false},color=if(selected)MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,shape=RoundedCornerShape(12.dp),modifier=Modifier.fillMaxWidth().height(56.dp)) {
                        Row(Modifier.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            Icon(item.icon,null,tint=if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.size(24.dp))
                            Text(item.title,fontSize=18.sp,fontWeight=if(selected)FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                } }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if(playerOpen) PlayerPage(session,track,displayedEngine,onClose={playerOpen=false})
                else if(page==Page.ACCOUNTS) {
                    AccountsPage(app,onQr={login=it},onWeb={context.startActivity(Intent(context,WebLoginActivity::class.java).putExtra("platform",it.id))})
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        if(detail!=null) IconButton(onClick={detail=null},modifier=Modifier.size(56.dp)){Icon(Icons.AutoMirrored.Rounded.ArrowBack,"返回")}
                        if(page==Page.SEARCH && detail==null) {
                            OutlinedTextField(query,{query=it},modifier=Modifier.weight(1f),singleLine=true,placeholder={Text("搜索歌曲或歌手")},shape=RoundedCornerShape(12.dp))
                            Button(onClick={if(submittedQuery==query.trim())load() else submittedQuery=query.trim()},enabled=query.isNotBlank(),modifier=Modifier.height(56.dp)){Text("搜索",fontSize=18.sp)}
                        }else{
                            Text(detail?.title ?: if(page==Page.MY)"我的平台歌单" else page.title,style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
                            IconButton(onClick={load()},enabled=!loading,modifier=Modifier.size(56.dp)){Icon(Icons.Rounded.Refresh,"刷新")}
                        }
                    }
                    if(detail==null) Row(Modifier.fillMaxWidth().padding(vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(page==Page.SEARCH) FilterChip(selected=searchPlatform==null,onClick={searchPlatform=null},label={Text("全部")},modifier=Modifier.heightIn(min=48.dp))
                        Platform.entries.forEach { p ->
                            FilterChip(selected=if(page==Page.SEARCH)searchPlatform==p.id else platform==p.id,onClick={if(page==Page.SEARCH)searchPlatform=p.id else platform=p.id},label={Text(p.title,fontSize=16.sp)},modifier=Modifier.heightIn(min=48.dp))
                        }
                    }
                    if(error.isNotBlank()) Row(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.weight(1f),maxLines=2)
                        TextButton(onClick={load()},enabled=!loading){Text("重试")}
                    }
                    if(loading)LinearProgressIndicator(Modifier.fillMaxWidth())
                    when {
                        songs.isNotEmpty()->Column(Modifier.weight(1f)){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Text("已加载 ${songs.size} 首",color=MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.weight(1f),style=MaterialTheme.typography.bodyMedium)
                                TextButton(enabled=!queueLoading,onClick={
                                    val playlist=detail
                                    if(playlist==null || !hasMore)session.play(songs)
                                    else { wholeListJob?.cancel();wholeListJob=scope.launch {
                                        queueLoading=true
                                        val intentAtStart=session.intentVersion.value
                                        try {
                                            val complete=songs.toMutableList();var nextPage=number+1;var more=true
                                            // long: 只有明确点击整单播放才补齐分页，避免浏览时预取整库。
                                            while(more && complete.size<3000) {
                                                val result=withContext(Dispatchers.IO){app.platforms.tracks(playlist,nextPage)}
                                                check(result.list.isNotEmpty() || result.page>=result.allPage){"歌单分页不完整，请稍后重试"}
                                                complete.addAll(result.list);more=result.page<result.allPage;nextPage++
                                            }
                                            check(!more){"该歌单超过 3000 首，请分批加入队列"}
                                            ensureActive()
                                            if(intentAtStart==session.intentVersion.value)session.play(complete.distinctBy{it.playbackIdentityKey()})
                                        }catch(e:CancellationException){throw e}catch(e:Exception){error=PlaybackSession.safeMessage(e)}finally{queueLoading=false}
                                    } }
                                }){Icon(Icons.Rounded.PlayArrow,null);Text(if(queueLoading)"正在加载整单…" else if(detail==null && hasMore)"播放已加载歌曲" else "全部播放")}
                            }
                            LazyColumn(Modifier.weight(1f)){
                                itemsIndexed(songs,key={_,m->m.playbackIdentityKey()}){i,m->TrackRow(m,i,track?.playbackIdentityKey()==m.playbackIdentityKey(),onPlay={session.play(songs,i)},onAdd={session.queue.add(m)})}
                                if(hasMore)item{LoadMore(loading){load(false)}}
                            }
                        }
                        lists.isNotEmpty()->LazyColumn(Modifier.weight(1f)) {
                            items(lists,key={it.source.value+it.id}){item->
                                Row(Modifier.fillMaxWidth().heightIn(min=80.dp).clickable{detail=item}.padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                                    Artwork(item.artworkUrl,56.dp,Modifier.clip(RoundedCornerShape(8.dp)))
                                    Column(Modifier.weight(1f)){Text(item.title,fontSize=19.sp,maxLines=1,overflow=TextOverflow.Ellipsis);Text(item.description ?: Platform.of(item.source.value).title,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium,maxLines=1,overflow=TextOverflow.Ellipsis)}
                                    Icon(Icons.Rounded.ChevronRight,"打开歌单",Modifier.size(28.dp))
                                };HorizontalDivider(color=MaterialTheme.colorScheme.surfaceVariant)
                            }
                            if(hasMore)item{LoadMore(loading){load(false)}}
                        }
                        !loading->Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                            Text(if(page==Page.SEARCH && submittedQuery.isBlank())"搜一首想听的歌" else if(error.isBlank())"暂无内容" else "",color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=20.sp)
                        }
                    }
                }
            }
        }
        if(playMessage.isNotBlank()) Row(Modifier.fillMaxWidth().padding(top=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(playMessage,fontSize=14.sp,maxLines=2,modifier=Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(!session.isResolving && track!=null) {
                TextButton(onClick={session.retry()}){Text("重试")}
                TextButton(onClick={query=listOf(track.name,track.singers.firstOrNull().orEmpty()).joinToString(" ");submittedQuery=query;searchPlatform=null;page=Page.SEARCH;detail=null;playerOpen=false}){Text("手动换平台")}
            }
        }
        PlaybackBar(track,displayedEngine,playback,queue.playMode,onOpen={playerOpen=true},onPrevious=session::previous,onToggle=session::toggle,onNext={session.next()},onQueue={queueOpen=true})
    }
    login?.let {LoginDialog(app,it){login=null}}
    if(queueOpen)AlertDialog(onDismissRequest={queueOpen=false},title={Text("播放队列 · ${queue.items.size} 首")},text={
        LazyColumn(Modifier.heightIn(max=300.dp).width(600.dp)) {
            itemsIndexed(queue.items,key={_,m->m.playbackIdentityKey()}){index,m->
                Row(Modifier.fillMaxWidth().heightIn(min=64.dp).clickable{session.select(index);queueOpen=false},verticalAlignment=Alignment.CenterVertically){
                    Text(m.name,modifier=Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis,color=if(index==queue.currentIndex)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    IconButton(onClick={session.removeQueueItem(index)},modifier=Modifier.size(56.dp)){Icon(Icons.Rounded.Close,"从队列移除")}
                }
            }
        }
    },confirmButton={TextButton(onClick={queueOpen=false}){Text("关闭")}},dismissButton={TextButton(onClick={session.clearQueue();queueOpen=false}){Text("清空队列")}})
}

@Composable
private fun TrackRow(music:MusicItem,index:Int,selected:Boolean,onPlay:()->Unit,onAdd:()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=72.dp).clickable(onClick=onPlay).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Text((index+1).toString(),Modifier.width(32.dp),fontSize=16.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(music.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=19.sp,color=if(selected)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            Text("${music.singers.joinToString(" / ")}  ·  ${Platform.of(music.source.value).title}",maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=14.sp)
        }
        IconButton(onClick=onAdd,Modifier.size(56.dp)){Icon(Icons.Rounded.PlaylistAdd,"加入队列")}
        IconButton(onClick=onPlay,Modifier.size(56.dp)){Icon(Icons.Rounded.PlayArrow,"播放 ${music.name}",Modifier.size(30.dp))}
    }
    HorizontalDivider(color=MaterialTheme.colorScheme.surfaceVariant)
}
@Composable private fun LoadMore(loading:Boolean,onLoad:()->Unit) {OutlinedButton(onClick=onLoad,enabled=!loading,modifier=Modifier.fillMaxWidth().padding(vertical=10.dp).height(52.dp)){Text(if(loading)"正在加载…" else "加载更多")}}

@Composable
private fun PlaybackBar(music:MusicItem?,state:PlayerState,playback:PlaybackUiState,mode:PlayMode,onOpen:()->Unit,onPrevious:()->Unit,onToggle:()->Unit,onNext:()->Unit,onQueue:()->Unit) {
    Surface(Modifier.fillMaxWidth().padding(top=8.dp).height(80.dp),shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(horizontal=14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Artwork(music?.artworkUrl,56.dp,Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick=onOpen))
            Column(Modifier.weight(1f).clickable(onClick=onOpen)) {
                Text(music?.name ?: "选择歌曲开始播放",maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=19.sp)
                Text(music?.singers?.joinToString(" / ") ?: "四个平台 · 一个播放器",maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(time(state.currentPositionMs)+" / "+time(state.durationMs ?: music?.durationMs ?: 0),fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onPrevious,Modifier.size(56.dp)){Icon(Icons.Rounded.SkipPrevious,"上一首",Modifier.size(30.dp))}
            FilledIconButton(onToggle,Modifier.size(60.dp),enabled=music!=null) {
                if(playback is PlaybackUiState.ResolvingUrl || state.isBuffering)CircularProgressIndicator(Modifier.size(26.dp),strokeWidth=2.dp,color=MaterialTheme.colorScheme.onPrimary)
                else Icon(if(state.isPlaying)Icons.Rounded.Pause else Icons.Rounded.PlayArrow,if(state.isPlaying)"暂停" else "播放",Modifier.size(34.dp))
            }
            IconButton(onNext,Modifier.size(56.dp)){Icon(Icons.Rounded.SkipNext,"下一首",Modifier.size(30.dp))}
            IconButton(onQueue,Modifier.size(56.dp)){Icon(Icons.AutoMirrored.Rounded.QueueMusic,"播放队列",Modifier.size(28.dp))}
        }
    }
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun ColumnScope.PlayerPage(session:PlaybackSession,music:MusicItem?,state:PlayerState,onClose:()->Unit) {
    val lyric by session.lyric.collectAsStateWithLifecycle()
    val queue by session.queue.state.collectAsStateWithLifecycle()
    var showLyric by rememberSaveable{mutableStateOf(true)}
    val listState=rememberLazyListState()
    val current=lyric.lines.indexOfLast{it.timeMs<=state.currentPositionMs}
    LaunchedEffect(current){if(current>=0 && !listState.isScrollInProgress)listState.animateScrollToItem((current-2).coerceAtLeast(0))}
    Row(verticalAlignment=Alignment.CenterVertically,modifier=Modifier.fillMaxWidth()){
        IconButton(onClose,Modifier.size(56.dp)){Icon(Icons.AutoMirrored.Rounded.ArrowBack,"返回列表")}
        Text(music?.name ?: "尚未选择歌曲",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis)
        TextButton(onClick={showLyric=!showLyric}){Text(if(showLyric)"封面" else "歌词")}
        TextButton(onClick={session.queue.cyclePlayMode()}){Text(queue.playMode.label)}
    }
    if(showLyric && lyric.lines.isNotEmpty())LazyColumn(state=listState,modifier=Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(20.dp),contentPadding=PaddingValues(vertical=20.dp)){
        itemsIndexed(lyric.lines){index,line->Text(line.text,modifier=Modifier.fillMaxWidth(),fontSize=if(index==current)26.sp else 21.sp,color=if(index==current)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,maxLines=3)}
    } else BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
        if(showLyric)Text("暂无同步歌词",color=MaterialTheme.colorScheme.onSurfaceVariant) else Artwork(music?.artworkUrl,minOf(maxHeight,240.dp),Modifier.clip(RoundedCornerShape(16.dp)))
    }
    var dragging by remember{mutableStateOf<Float?>(null)}
    val duration=(state.durationMs ?: music?.durationMs ?: 0).coerceAtLeast(1)
    Slider(value=dragging ?: state.currentPositionMs.toFloat().coerceIn(0f,duration.toFloat()),onValueChange={dragging=it},onValueChangeFinished={dragging?.let {session.player.seekTo(it.toLong())};dragging=null},valueRange=0f..duration.toFloat(),enabled=music!=null && state.currentUrl!=null)
}

@Composable
private fun AccountsPage(app:MusicApplication,onQr:(Platform)->Unit,onWeb:(Platform)->Unit) {
    val accounts by app.accounts.accounts.collectAsStateWithLifecycle()
    val autoPlay by app.playbackSession.autoPlay.collectAsStateWithLifecycle()
    val scope=rememberCoroutineScope()
    var message by remember{mutableStateOf("")}
    Text("账号与播放",style=MaterialTheme.typography.titleLarge,modifier=Modifier.padding(vertical=14.dp))
    LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        items(Platform.entries){platform->
            val account=accounts[platform.id]
            Row(Modifier.fillMaxWidth().heightIn(min=76.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(platform.title,fontSize=20.sp)
                    Text(account?.let{if(it.verified)it.displayName else "已保存凭据 · 身份待验证"} ?: "未登录",fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(account!=null) {
                    TextButton(onClick={scope.launch {try{val result=withContext(Dispatchers.IO){app.platforms.verify(account)};if(app.accounts.updateVerified(account,result))message=if(result.verified)"${platform.title}账号已验证" else "${platform.title}网页登录已保存，身份验证尚未接通"}catch(e:CancellationException){throw e}catch(e:Exception){message=PlaybackSession.safeMessage(e)}}}){Text("验证")}
                    TextButton(onClick={scope.launch {app.playbackSession.logout(platform.id);message="${platform.title}已退出登录"}}){Text("退出")}
                }
                OutlinedButton(onClick={if(platform==Platform.NETEASE || platform==Platform.KUGOU)onQr(platform) else onWeb(platform)},modifier=Modifier.height(52.dp)) {
                    Text(if(platform==Platform.NETEASE || platform==Platform.KUGOU)"扫码登录" else "网页登录")
                }
            };HorizontalDivider(color=MaterialTheme.colorScheme.surfaceVariant)
        }
        item {
            Row(Modifier.fillMaxWidth().heightIn(min=64.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f)){Text("启动后继续播放");Text("关闭时恢复队列和位置，等待手动播放",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                Switch(autoPlay,app.playbackSession::setAutoPlay)
            }
        }
        item {if(message.isNotBlank())Text(message,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}
private fun time(ms:Long):String="${ms.coerceAtLeast(0)/60000}:${((ms.coerceAtLeast(0)/1000)%60).toString().padStart(2,'0')}"
