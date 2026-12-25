// SPDX-License-Identifier: AGPL-3.0-or-later
using LibVLCSharp.Shared;
using LibVLCSharp.WinForms;
using System.Drawing;
using System.Windows.Forms;

namespace PaulsPortal;
static class Program
{
    [STAThread]
    static int Main(string[] args)
    {
        try
        {
            if(args.Contains("--self-test")){Registry.SelfTest();Core.Initialize();using var test=new LibVLC("--no-audio");using var player=new MediaPlayer(test);return 0;}
            ApplicationConfiguration.Initialize();
            Core.Initialize();
            using var vlc=new LibVLC("--no-audio","--no-video-title-show");
            Application.Run(new PortalForm(vlc));return 0;
        }
        catch(Exception e)
        {
            if(!args.Contains("--self-test"))MessageBox.Show(e.Message,"Paul's Portal");
            else Console.Error.WriteLine(e);
            return 1;
        }
    }
}
sealed class PortalForm : Form
{
    static readonly Color Bg=Color.FromArgb(9,19,30),PanelColor=Color.FromArgb(21,40,58),Ink=Color.FromArgb(230,240,250),Muted=Color.FromArgb(162,182,198),Accent=Color.FromArgb(76,219,194);
    readonly LibVLC vlc; Preferences prefs;
    readonly FlowLayoutPanel toolbar=new(){Dock=DockStyle.Top,Height=50,WrapContents=false,AutoScroll=true};
    readonly TableLayoutPanel grid=new(){Dock=DockStyle.Fill,BackColor=Bg};
    readonly Label status=new(){Dock=DockStyle.Bottom,Height=30,TextAlign=ContentAlignment.MiddleLeft};
    readonly TextBox url=new(){Width=285};readonly NumericUpDown port=new(){Minimum=1,Maximum=65535,Width=75};
    readonly ComboBox layout=new(){DropDownStyle=ComboBoxStyle.DropDownList,Width=60};
    readonly Button syncButton=new(){Text="Sync"};
    readonly Button pageButton=new(){Text="Page 1"};
    readonly Button autoButton=new(){Text="Auto"};
    readonly System.Windows.Forms.Timer timer=new(){Interval=500};
    readonly List<Feed> feeds=new();
    readonly CancellationTokenSource lifetime=new();
    int page,full=-1;bool rotating,closing;int generation;
    DateTime nextRotation;
    List<Camera> Active=>prefs.Cameras.Where(c=>c.Selected).ToList();
    public PortalForm(LibVLC vlc)
    {
        this.vlc=vlc;
        try{prefs=Registry.Load();}catch(Exception e){throw new InvalidDataException("Saved settings could not be read. Existing file was not reset.",e);}
        Text="Paul's Portal · Made for Dad — Christmas 2026";
        MinimumSize=new Size(850,500);Size=new Size(1250,800);BackColor=Bg;ForeColor=Ink;KeyPreview=true;
        toolbar.BackColor=PanelColor;toolbar.Padding=new Padding(7);status.ForeColor=Muted;status.BackColor=PanelColor;
        Controls.Add(grid);Controls.Add(status);Controls.Add(toolbar);
        var title=new Label{Text="PAUL'S PORTAL",ForeColor=Accent,AutoSize=true,Font=new Font("Segoe UI",12,FontStyle.Bold),Margin=new Padding(4,7,8,0)};
        toolbar.Controls.Add(title);url.Text=prefs.Origin;url.PlaceholderText="HTTPS portal address";toolbar.Controls.Add(url);
        port.Value=prefs.Port;toolbar.Controls.Add(port);
        AddButton(syncButton,async()=>await Sync());
        layout.Items.AddRange(Enumerable.Range(1,12).Select(i=>(object)i.ToString()).ToArray());layout.SelectedIndex=prefs.Layout-1;
        layout.SelectedIndexChanged+=(_,_)=>{prefs.Layout=layout.SelectedIndex+1;page=0;Persist();Render();};toolbar.Controls.Add(layout);
        AddButton(new Button{Text="Arrange"},Arrange);AddButton(pageButton,()=>{if(full>=0)ExitFull();else{page=(page+1)%Math.Max(1,(Active.Count+prefs.Layout-1)/prefs.Layout);Render();}});
        AddButton(new Button{Text="Full screen"},()=>{if(full>=0)ExitFull();else if(Active.Count>0){full=Math.Min(page*prefs.Layout,Active.Count-1);Render();}});
        AddButton(autoButton,ToggleAuto);
        AddButton(new Button{Text="Options"},Options);
        AddButton(new Button{Text="Reconnect"},Render);
        timer.Tick+=(_,_)=>Tick();timer.Start();
        Shown+=async(_,_)=>{Render();if(prefs.Origin!="")await Sync();};
        FormClosing+=(_,_)=>{closing=true;lifetime.Cancel();timer.Stop();StopFeeds();};
        KeyDown+=(_,e)=>{if(full<0)return;switch(e.KeyCode){case Keys.Left:Step(-1);break;case Keys.Right:Step(1);break;case Keys.Escape:ExitFull();break;case Keys.Space:ToggleAuto();break;default:return;}e.Handled=true;e.SuppressKeyPress=true;};
    }
    void AddButton(Button b,Action action)
    {
        b.AutoSize=true;b.FlatStyle=FlatStyle.Flat;b.BackColor=PanelColor;b.ForeColor=Ink;b.Click+=(_,_)=>action();toolbar.Controls.Add(b);
    }
    void Persist()
    {
        try{Registry.Save(prefs);}catch(Exception e){status.Text="Settings not saved: "+e.Message;}
    }
    async Task Sync()
    {
        syncButton.Enabled=false;
        try
        {
            string origin=Registry.Normalize(url.Text);int rtsp=(int)port.Value;
            status.Text="Synchronizing camera list…";
            var fresh=await Registry.Fetch(origin,lifetime.Token);
            if(closing)return;
            bool same=string.Equals(prefs.Origin,origin,StringComparison.OrdinalIgnoreCase);
            if(!same&&prefs.Cameras.Count>0&&MessageBox.Show("Replace the saved list with cameras from the new portal?","Change portal",MessageBoxButtons.YesNo)!=DialogResult.Yes)return;
            var next=new Preferences{Origin=origin,Port=rtsp,Layout=prefs.Layout,Cache=prefs.Cache,Rotation=prefs.Rotation,Cameras=Registry.Merge(same?prefs.Cameras:new(),fresh)};
            Registry.Save(next);prefs=next;url.Text=origin;page=0;full=-1;rotating=false;
            Render();status.Text="Synced "+prefs.Cameras.Count+" cameras · SD only";
        }
        catch(OperationCanceledException) when(closing){}
        catch(Exception e){if(!closing)status.Text="Sync failed — saved cameras kept. "+e.Message;}
        finally{if(!closing)syncButton.Enabled=true;}
    }
    void StopFeeds()
    {
        generation++;
        foreach(var feed in feeds)feed.Dispose();
        feeds.Clear();
    }
    void Render()
    {
        if(closing)return;
        StopFeeds();grid.SuspendLayout();
        foreach(Control c in grid.Controls.Cast<Control>().ToArray())c.Dispose();
        grid.Controls.Clear();grid.ColumnStyles.Clear();grid.RowStyles.Clear();
        var active=Active;int pages=Math.Max(1,(active.Count+prefs.Layout-1)/prefs.Layout);
        page=Math.Clamp(page,0,pages-1);if(full>=active.Count)full=-1;
        var shown=full>=0?active.Skip(full).Take(1).ToList():active.Skip(page*prefs.Layout).Take(prefs.Layout).ToList();
        int slots=full>=0?1:prefs.Layout,cols=slots<=2?slots:slots<=4?2:slots<=9?3:4,rows=(slots+cols-1)/cols;
        grid.ColumnCount=cols;grid.RowCount=rows;
        for(int i=0;i<cols;i++)grid.ColumnStyles.Add(new ColumnStyle(SizeType.Percent,100f/cols));
        for(int i=0;i<rows;i++)grid.RowStyles.Add(new RowStyle(SizeType.Percent,100f/rows));
        for(int i=0;i<shown.Count;i++)
        {
            var camera=shown[i];int index=active.FindIndex(c=>c.Id==camera.Id);
            var feed=new Feed(vlc,Registry.Stream(prefs,camera),camera.Name,prefs.Cache,()=>{full=index;Render();});
            feeds.Add(feed);grid.Controls.Add(feed.Box,i%cols,i/cols);
        }
        if(shown.Count==0)grid.Controls.Add(new Label{Text="Connect to Tailscale and enter your portal address, then Sync.",Dock=DockStyle.Fill,ForeColor=Muted,TextAlign=ContentAlignment.MiddleCenter},0,0);
        grid.ResumeLayout();pageButton.Text=full>=0?"Back to grid":"Page "+(page+1)+"/"+pages;
        autoButton.Text=rotating?"Pause":"Auto";
        nextRotation=DateTime.UtcNow.AddSeconds(prefs.Rotation);
        status.Text=full>=0?"← / → switch cameras · Space rotates · Esc returns to grid":active.Count+" selected · "+shown.Count+" visible · SD / RTSP TCP";
        int marker=generation;_ = StartFeeds(marker);
    }
    async Task StartFeeds(int marker)
    {
        foreach(var feed in feeds.ToArray())
        {
            if(closing||marker!=generation)return;
            feed.Start();await Task.Delay(250);
        }
    }
    void ExitFull(){rotating=false;full=-1;Render();}
    void Step(int direction)
    {
        int n=Active.Count;if(n<2)return;full=(full+n+direction)%n;Render();
    }
    void ToggleAuto()
    {
        if(Active.Count==0)return;
        if(full<0){full=Math.Min(page*prefs.Layout,Active.Count-1);rotating=true;Render();}
        else{rotating=!rotating;autoButton.Text=rotating?"Pause":"Auto";nextRotation=DateTime.UtcNow.AddSeconds(prefs.Rotation);}
    }
    void Tick()
    {
        foreach(var feed in feeds.ToArray())feed.Tick();
        if(rotating&&full>=0&&Active.Count>1&&DateTime.UtcNow>=nextRotation)Step(1);
    }
    void Arrange()
    {
        using var dialog=new Form{Text="Choose and arrange cameras",Size=new Size(470,530),StartPosition=FormStartPosition.CenterParent,BackColor=Bg,ForeColor=Ink};
        var list=new CheckedListBox{Dock=DockStyle.Fill,CheckOnClick=true,BackColor=PanelColor,ForeColor=Ink};
        var order=prefs.Cameras.ToList();foreach(var c in order)list.Items.Add(c.Name,c.Selected);
        var buttons=new FlowLayoutPanel{Dock=DockStyle.Bottom,Height=48};dialog.Controls.Add(list);dialog.Controls.Add(buttons);
        void Move(int delta)
        {
            int i=list.SelectedIndex,j=i+delta;if(i<0||j<0||j>=order.Count)return;
            bool a=list.GetItemChecked(i),b=list.GetItemChecked(j);
            (order[i],order[j])=(order[j],order[i]);list.Items[i]=order[i].Name;list.Items[j]=order[j].Name;
            list.SetItemChecked(i,b);list.SetItemChecked(j,a);list.SelectedIndex=j;
        }
        Button up=new(){Text="Move up"},down=new(){Text="Move down"},save=new(){Text="Apply"},cancel=new(){Text="Cancel"};
        up.Click+=(_,_)=>Move(-1);down.Click+=(_,_)=>Move(1);save.Click+=(_,_)=>{dialog.DialogResult=DialogResult.OK;};cancel.Click+=(_,_)=>dialog.Close();
        buttons.Controls.AddRange(new Control[]{up,down,save,cancel});
        if(dialog.ShowDialog(this)==DialogResult.OK)
        {
            prefs.Cameras=order.Select((c,i)=>c with{Selected=list.GetItemChecked(i)}).ToList();
            Persist();page=0;full=-1;rotating=false;Render();
        }
    }
    void Options()
    {
        using var dialog=new Form{Text="Playback options",Size=new Size(370,250),StartPosition=FormStartPosition.CenterParent,BackColor=Bg,ForeColor=Ink};
        var panel=new FlowLayoutPanel{Dock=DockStyle.Fill,FlowDirection=FlowDirection.TopDown,WrapContents=false,Padding=new Padding(12)};
        var cache=new NumericUpDown{Minimum=150,Maximum=2000,Increment=50,Value=prefs.Cache};
        var interval=new ComboBox{DropDownStyle=ComboBoxStyle.DropDownList};interval.Items.AddRange(new object[]{"5","10","15","30","60"});interval.SelectedItem=prefs.Rotation.ToString();
        panel.Controls.Add(new Label{Text="Network buffer (ms)",AutoSize=true});panel.Controls.Add(cache);
        panel.Controls.Add(new Label{Text="Full-screen rotation (seconds)",AutoSize=true});panel.Controls.Add(interval);
        var save=new Button{Text="Apply"};save.Click+=(_,_)=>dialog.DialogResult=DialogResult.OK;panel.Controls.Add(save);dialog.Controls.Add(panel);
        bool was=rotating;rotating=false;
        if(dialog.ShowDialog(this)==DialogResult.OK){prefs.Cache=(int)cache.Value;prefs.Rotation=int.Parse((string)interval.SelectedItem!);Persist();rotating=was;Render();}
        else{rotating=was;nextRotation=DateTime.UtcNow.AddSeconds(prefs.Rotation);}
    }
    sealed class Feed : IDisposable
    {
        public readonly Panel Box=new(){Dock=DockStyle.Fill,Margin=new Padding(4),BackColor=Color.Black};
        readonly VideoView video=new(){Dock=DockStyle.Fill};
        readonly Label heading=new(){Dock=DockStyle.Top,Height=26,ForeColor=Ink,BackColor=PanelColor,TextAlign=ContentAlignment.MiddleLeft,Cursor=Cursors.Hand};
        readonly MediaPlayer player;readonly Media media;readonly string name;
        bool disposed,started;int error;DateTime retryAt,attempt;int failures;
        public Feed(LibVLC vlc,Uri uri,string name,int cache,Action enlarge)
        {
            this.name=name;heading.Text=name+" · connecting";heading.Click+=(_,_)=>enlarge();
            player=new MediaPlayer(vlc);media=new Media(vlc,uri);
            media.AddOption(":rtsp-tcp");media.AddOption(":network-caching="+cache);media.AddOption(":no-audio");
            player.EncounteredError+=(_,_)=>Interlocked.Exchange(ref error,1);
            player.EndReached+=(_,_)=>Interlocked.Exchange(ref error,1);
            video.MediaPlayer=player;Box.Controls.Add(video);Box.Controls.Add(heading);
        }
        public void Start()
        {
            if(disposed)return;
            started=true;attempt=DateTime.UtcNow;heading.Text=name+" · connecting";
            try{if(!player.Play(media))Interlocked.Exchange(ref error,1);}catch{Interlocked.Exchange(ref error,1);}
        }
        public void Tick()
        {
            if(disposed||!started)return;
            var now=DateTime.UtcNow;
            if(Interlocked.Exchange(ref error,0)!=0||(retryAt==default&&!player.IsPlaying&&(now-attempt).TotalSeconds>20))
            {
                if(retryAt==default){failures=Math.Min(failures+1,4);retryAt=now.AddSeconds(2*failures);heading.Text=name+" · retrying";}
            }
            if(retryAt!=default&&now>=retryAt)
            {
                retryAt=default;try{player.Stop();}catch{}Start();
            }
            if(player.IsPlaying&&retryAt==default){heading.Text=name+" · live";if((now-attempt).TotalSeconds>30)failures=0;}
        }
        public void Dispose()
        {
            if(disposed)return;disposed=true;
            try{player.Stop();}catch{}
            video.MediaPlayer=null;player.Dispose();media.Dispose();Box.Dispose();
        }
    }
}
